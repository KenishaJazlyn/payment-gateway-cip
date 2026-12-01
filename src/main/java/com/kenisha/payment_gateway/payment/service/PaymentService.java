package com.kenisha.payment_gateway.payment.service;

import com.kenisha.payment_gateway.payment.dto.CreatePaymentRequest;
import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.exception.DuplicateOrderException;
import com.kenisha.payment_gateway.payment.exception.PaymentNotFoundException;
import com.kenisha.payment_gateway.payment.repository.PaymentTransactionRepository;
import com.kenisha.payment_gateway.integration.corebank.client.CoreBankingClient;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitRequest;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitResponse;
import com.kenisha.payment_gateway.integration.biller.client.BillerClient;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentRequest;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentResponse;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentTransactionRepository repository;
    private final CoreBankingClient coreBankingClient;
    private final BillerClient billerClient;

    public PaymentService(PaymentTransactionRepository repository, CoreBankingClient coreBankingClient,
                          BillerClient billerClient) {
        this.repository = repository;
        this.coreBankingClient = coreBankingClient;
        this.billerClient = billerClient;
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
            CoreBankDebitResponse debitResponse = coreBankingClient.debit(
                    new CoreBankDebitRequest(saved.getAccount(), saved.getAmount()));

            if (debitResponse != null && "SUCCESS".equalsIgnoreCase(debitResponse.status())
                    && debitResponse.corebankReference() != null
                    && !debitResponse.corebankReference().isBlank()) {
                saved.recordCorebankReference(debitResponse.corebankReference());
                // Store the debit reference before contacting the biller.
                saved = repository.save(saved);
            } else {
                String reference = debitResponse == null ? null : debitResponse.corebankReference();
                saved.markFailed(reference, null);
                log.info("Core Banking declined debit for payment transaction {}", saved.getId());
                return repository.save(saved);
            }
        } catch (FeignException exception) {
            saved.markFailed(null, null);
            log.warn("Core Banking debit call failed for payment transaction {}", saved.getId());
            return repository.save(saved);
        }

        try {
            BillerPaymentResponse billerResponse = billerClient.pay(new BillerPaymentRequest(
                    saved.getOrderId(), saved.getAmount(), toBillerPaymentMethod(saved.getPaymentMethod())));

            if (billerResponse != null && "SUCCESS".equalsIgnoreCase(billerResponse.status())
                    && billerResponse.billerReference() != null
                    && !billerResponse.billerReference().isBlank()) {
                saved.markSuccessful(saved.getCorebankReference(), billerResponse.billerReference());
            } else {
                String reference = billerResponse == null ? null : billerResponse.billerReference();
                saved.markFailed(saved.getCorebankReference(), reference);
                log.info("Biller declined payment transaction {}", saved.getId());
            }
        } catch (FeignException exception) {
            saved.markFailed(saved.getCorebankReference(), null);
            log.warn("Biller call failed for payment transaction {}", saved.getId());
        }

        // Repository saves run in their own transactions; remote calls stay outside DB transactions.
        return repository.save(saved);
    }

    private String toBillerPaymentMethod(String paymentMethod) {
        if ("VIRTUAL_ACCOUNT".equalsIgnoreCase(paymentMethod) || "VA".equalsIgnoreCase(paymentMethod)) {
            return "VA";
        }
        return paymentMethod;
    }

    @Transactional(readOnly = true)
    public PaymentTransaction getById(UUID id) {
        return repository.findById(id).orElseThrow(() -> new PaymentNotFoundException(id));
    }
}
