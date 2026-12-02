package com.kenisha.payment_gateway.payment.service;

import com.kenisha.payment_gateway.payment.dto.CreatePaymentRequest;
import com.kenisha.payment_gateway.integration.DownstreamCallExecutor;
import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.event.PaymentResultEventPublisher;
import com.kenisha.payment_gateway.payment.exception.DuplicateOrderException;
import com.kenisha.payment_gateway.payment.exception.PaymentNotFoundException;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;
import com.kenisha.payment_gateway.payment.repository.PaymentTransactionRepository;
import com.kenisha.payment_gateway.integration.corebank.client.CoreBankingClient;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitRequest;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitResponse;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankReversalRequest;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankReversalResponse;
import com.kenisha.payment_gateway.integration.biller.client.BillerClient;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentRequest;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentResponse;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentTransactionRepository repository;
    private final DownstreamCallExecutor downstreamCallExecutor;
    private final CoreBankingClient coreBankingClient;
    private final BillerClient billerClient;
    private final PaymentResultEventPublisher eventPublisher;

    public PaymentService(PaymentTransactionRepository repository, DownstreamCallExecutor downstreamCallExecutor,
                          CoreBankingClient coreBankingClient,
                          BillerClient billerClient, PaymentResultEventPublisher eventPublisher) {
        this.repository = repository;
        this.downstreamCallExecutor = downstreamCallExecutor;
        this.coreBankingClient = coreBankingClient;
        this.billerClient = billerClient;
        this.eventPublisher = eventPublisher;
    }

    public PaymentTransaction create(CreatePaymentRequest request) {
        if (repository.existsByOrderId(request.orderId())) {
            throw new DuplicateOrderException(request.orderId());
        }

        PaymentTransaction transaction = new PaymentTransaction(
                request.orderId(),
                request.channel(),
                request.amount(),
                request.account(),
                request.currency(),
                request.paymentMethod()
        );
        // Persist PENDING before the network call so a downstream failure still leaves an auditable row.
        PaymentTransaction saved = repository.save(transaction);

        try {
            CoreBankDebitRequest debitRequest = new CoreBankDebitRequest(saved.getAccount(), saved.getAmount());
            String idempotencyKey = saved.getId().toString();
            CoreBankDebitResponse debitResponse = downstreamCallExecutor.execute("core-banking", () ->
                    coreBankingClient.debit(debitRequest, idempotencyKey));

            if (debitResponse != null && "SUCCESS".equalsIgnoreCase(debitResponse.status())
                    && debitResponse.corebankReference() != null
                    && !debitResponse.corebankReference().isBlank()) {
                saved.recordCorebankReference(debitResponse.corebankReference());
                // Store the debit reference before contacting the biller.
                saved = repository.save(saved);
            } else {
                String reference = debitResponse == null ? null : debitResponse.corebankReference();
                String reason;
                if (debitResponse == null) {
                    reason = "Core Banking did not return a response";
                } else if ("SUCCESS".equalsIgnoreCase(debitResponse.status())) {
                    reason = "Core Banking returned SUCCESS without a reference";
                    saved.markReversalPending(reason + "; reversal pending");
                    log.warn("Core Banking debit succeeded without a reference for payment transaction {}",
                            saved.getId());
                    return reverseDebit(saved, reason);
                } else {
                    reason = messageOrDefault(debitResponse.message(), "Insufficient balance");
                }
                saved.markFailed(reference, null, reason);
                log.info("Core Banking declined debit for payment transaction {}", saved.getId());
                return saveAndPublish(saved);
            }
        } catch (FeignException | CallNotPermittedException exception) {
            saved.markFailed(null, null, "Core Banking service unavailable");
            log.warn("Core Banking debit call failed for payment transaction {}", saved.getId());
            return saveAndPublish(saved);
        }

        try {
            BillerPaymentRequest billerRequest = new BillerPaymentRequest(saved.getOrderId(), saved.getAmount(),
                    toBillerPaymentMethod(saved.getPaymentMethod()));
            String idempotencyKey = saved.getId().toString();
            BillerPaymentResponse billerResponse = downstreamCallExecutor.execute("biller", () ->
                    billerClient.pay(billerRequest, idempotencyKey));

            if (billerResponse != null && "SUCCESS".equalsIgnoreCase(billerResponse.status())
                    && billerResponse.billerReference() != null
                    && !billerResponse.billerReference().isBlank()) {
                saved.markSuccessful(saved.getCorebankReference(), billerResponse.billerReference());
            } else {
                String reference = billerResponse == null ? null : billerResponse.billerReference();
                String reason;
                if (billerResponse == null) {
                    reason = "Biller did not return a response";
                } else if ("SUCCESS".equalsIgnoreCase(billerResponse.status())) {
                    reason = "Biller returned SUCCESS without a reference";
                } else {
                    reason = messageOrDefault(billerResponse.message(), "Biller payment failed");
                }
                saved.markFailed(saved.getCorebankReference(), reference, reason);
                log.info("Biller declined payment transaction {}", saved.getId());
                return reverseDebit(saved, reason);
            }
        } catch (FeignException | CallNotPermittedException exception) {
            saved.markReversalPending("Biller service unavailable; debit reversal pending");
            log.warn("Biller call failed for payment transaction {}", saved.getId());
            return reverseDebit(saved, "Biller service unavailable");
        }

        // Repository saves run in their own transactions; remote calls stay outside DB transactions.
        return saveAndPublish(saved);
    }

    private PaymentTransaction saveAndPublish(PaymentTransaction transaction) {
        PaymentTransaction saved = repository.save(transaction);
        if (saved.getStatus() == PaymentStatus.SUCCESS) {
            eventPublisher.publish(saved);
        }
        return saved;
    }

    private PaymentTransaction reverseDebit(PaymentTransaction transaction, String billerFailure) {
        // Persist a durable reconciliation marker before the reversal call. If the process
        // stops here, operators can find and retry this transaction from the database.
        transaction.markReversalPending(messageOrDefault(billerFailure + "; debit reversal pending",
                "Debit reversal pending"));
        repository.save(transaction);
        try {
            CoreBankReversalRequest request = new CoreBankReversalRequest(transaction.getAccount(),
                    transaction.getAmount(), transaction.getCorebankReference());
            CoreBankReversalResponse response = downstreamCallExecutor.execute("core-banking", () ->
                    coreBankingClient.reverse(request, transaction.getId() + "-reversal"));
            if (response != null && "SUCCESS".equalsIgnoreCase(response.status())
                    && response.reversalReference() != null && !response.reversalReference().isBlank()) {
                transaction.recordReversal(response.reversalReference(), billerFailure);
            } else {
                String reason = response == null ? "Core Banking did not return a reversal response"
                        : messageOrDefault(response.message(), "Core Banking reversal failed");
                // A reference returned alongside a FAILED response is not proof of a completed reversal.
                transaction.recordReversal(null,
                        messageOrDefault(billerFailure + "; reversal pending: " + reason, "Debit reversal pending"));
                log.error("Debit reversal needs reconciliation for payment transaction {}", transaction.getId());
            }
        } catch (FeignException | CallNotPermittedException exception) {
            transaction.recordReversal(null,
                    messageOrDefault(billerFailure + "; reversal pending: Core Banking service unavailable",
                            "Debit reversal pending"));
            log.error("Debit reversal call failed; transaction {} needs reconciliation", transaction.getId());
        }
        return saveAndPublish(transaction);
    }

    private String toBillerPaymentMethod(String paymentMethod) {
        if ("VIRTUAL_ACCOUNT".equalsIgnoreCase(paymentMethod) || "VA".equalsIgnoreCase(paymentMethod)) {
            return "VA";
        }
        return paymentMethod;
    }

    private String messageOrDefault(String message, String defaultMessage) {
        if (message == null || message.isBlank()) {
            return defaultMessage;
        }
        return message.length() > 255 ? message.substring(0, 255) : message;
    }

    @Transactional(readOnly = true)
    public PaymentTransaction getById(UUID id) {
        return repository.findById(id).orElseThrow(() -> new PaymentNotFoundException(id));
    }
}
