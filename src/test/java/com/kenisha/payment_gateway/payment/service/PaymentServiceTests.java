package com.kenisha.payment_gateway.payment.service;

import com.kenisha.payment_gateway.integration.biller.client.BillerClient;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentRequest;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentResponse;
import com.kenisha.payment_gateway.integration.corebank.client.CoreBankingClient;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitRequest;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitResponse;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankReversalResponse;
import com.kenisha.payment_gateway.payment.dto.CreatePaymentRequest;
import com.kenisha.payment_gateway.integration.DownstreamCallExecutor;
import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.event.PaymentResultEventPublisher;
import com.kenisha.payment_gateway.payment.exception.DuplicateOrderException;
import com.kenisha.payment_gateway.payment.exception.PaymentNotFoundException;
import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;
import com.kenisha.payment_gateway.payment.repository.PaymentTransactionRepository;
import feign.FeignException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTests {

    @Mock
    private PaymentTransactionRepository repository;

    @Mock
    private DownstreamCallExecutor downstreamCallExecutor;

    @Mock
    private CoreBankingClient coreBankingClient;

    @Mock
    private BillerClient billerClient;

    @Mock
    private PaymentResultEventPublisher eventPublisher;

    private PaymentService service;

    @BeforeEach
    void setUp() {
        service = new PaymentService(repository, downstreamCallExecutor, coreBankingClient, billerClient, eventPublisher);
        lenient().when(downstreamCallExecutor.execute(anyString(), any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get());
        lenient().when(repository.save(any(PaymentTransaction.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(coreBankingClient.reverse(any(), anyString()))
                .thenReturn(new CoreBankReversalResponse("REV-DEFAULT", "SUCCESS", null));
    }

    @Test
    void createsSuccessfulPaymentAndMapsVirtualAccountMethod() {
        when(coreBankingClient.debit(any(CoreBankDebitRequest.class), anyString()))
                .thenReturn(new CoreBankDebitResponse("CB-1", "success", null));
        when(billerClient.pay(any(BillerPaymentRequest.class), anyString()))
                .thenReturn(new BillerPaymentResponse("BILL-1", "SUCCESS", null));

        PaymentTransaction result = service.create(request("VIRTUAL_ACCOUNT"));

        assertEquals(PaymentStatus.SUCCESS, result.getStatus());
        assertNull(result.getFailureReason());
        assertEquals("CB-1", result.getCorebankReference());
        assertEquals("BILL-1", result.getBillerReference());
        verify(eventPublisher).publish(result);
        ArgumentCaptor<CoreBankDebitRequest> debit = ArgumentCaptor.forClass(CoreBankDebitRequest.class);
        ArgumentCaptor<BillerPaymentRequest> biller = ArgumentCaptor.forClass(BillerPaymentRequest.class);
        ArgumentCaptor<String> coreBankIdempotencyKey = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> billerIdempotencyKey = ArgumentCaptor.forClass(String.class);
        verify(coreBankingClient).debit(debit.capture(), coreBankIdempotencyKey.capture());
        verify(billerClient).pay(biller.capture(), billerIdempotencyKey.capture());
        assertEquals("1234567890", debit.getValue().account());
        assertEquals(new BigDecimal("250000.00"), debit.getValue().amount());
        assertEquals("INV-12345", biller.getValue().orderId());
        assertEquals(new BigDecimal("250000.00"), biller.getValue().amount());
        assertEquals("VA", biller.getValue().paymentMethod());
        assertEquals(result.getId().toString(), coreBankIdempotencyKey.getValue());
        assertEquals(result.getId().toString(), billerIdempotencyKey.getValue());
        InOrder order = inOrder(repository, coreBankingClient, billerClient);
        order.verify(repository).save(any(PaymentTransaction.class));
        order.verify(coreBankingClient).debit(any(CoreBankDebitRequest.class), anyString());
        order.verify(repository).save(any(PaymentTransaction.class));
        order.verify(billerClient).pay(any(BillerPaymentRequest.class), anyString());
        order.verify(repository).save(any(PaymentTransaction.class));
    }

    @Test
    void passesOtherPaymentMethodsThroughToBiller() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString())).thenReturn(new BillerPaymentResponse("BILL-1", "SUCCESS", null));

        service.create(request("CREDIT_CARD"));

        ArgumentCaptor<BillerPaymentRequest> biller = ArgumentCaptor.forClass(BillerPaymentRequest.class);
        verify(billerClient).pay(biller.capture(), anyString());
        assertEquals("CREDIT_CARD", biller.getValue().paymentMethod());
    }

    @Test
    void preservesAlreadyAbbreviatedVirtualAccountMethod() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString())).thenReturn(new BillerPaymentResponse("BILL-1", "SUCCESS", null));

        service.create(request("va"));

        ArgumentCaptor<BillerPaymentRequest> biller = ArgumentCaptor.forClass(BillerPaymentRequest.class);
        verify(billerClient).pay(biller.capture(), anyString());
        assertEquals("VA", biller.getValue().paymentMethod());
    }

    @Test
    void failsAndSkipsBillerWhenCoreBankDeclines() {
        when(coreBankingClient.debit(any(), anyString()))
                .thenReturn(new CoreBankDebitResponse("CB-DECLINED", "FAILED", "Insufficient balance"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-DECLINED", result.getCorebankReference());
        assertEquals("Insufficient balance", result.getFailureReason());
        verify(eventPublisher, never()).publish(any());
        assertEquals(2L, org.mockito.Mockito.mockingDetails(repository).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("save")).count());
        verify(billerClient, never()).pay(any(), anyString());
    }

    @Test
    void usesAssessmentDefaultMessageWhenCoreBankDeclinesWithoutMessage() {
        when(coreBankingClient.debit(any(), anyString()))
                .thenReturn(new CoreBankDebitResponse(null, "FAILED", null));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("Insufficient balance", result.getFailureReason());
    }

    @Test
    void truncatesLongDownstreamFailureMessageToDatabaseColumnLimit() {
        String longMessage = "x".repeat(300);
        when(coreBankingClient.debit(any(), anyString()))
                .thenReturn(new CoreBankDebitResponse(null, "FAILED", longMessage));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(255, result.getFailureReason().length());
        assertEquals(longMessage.substring(0, 255), result.getFailureReason());
    }

    @Test
    void failsWhenCoreBankReturnsNull() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(null);

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("Core Banking did not return a response", result.getFailureReason());
        assertNull(result.getCorebankReference());
        verify(billerClient, never()).pay(any(), anyString());
    }

    @Test
    void failsWhenCoreBankReportsSuccessWithoutReference() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse(null, "SUCCESS", null));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("Core Banking returned SUCCESS without a reference", result.getFailureReason());
        assertEquals("REV-DEFAULT", result.getReversalReference());
        verify(coreBankingClient).reverse(any(), anyString());
        verify(billerClient, never()).pay(any(), anyString());
    }

    @Test
    void failsWhenCoreBankReturnsBlankReference() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("  ", "SUCCESS", null));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertNull(result.getCorebankReference());
        assertEquals("REV-DEFAULT", result.getReversalReference());
        assertEquals("Core Banking returned SUCCESS without a reference", result.getFailureReason());
        verify(billerClient, never()).pay(any(), anyString());
    }

    @Test
    void failsWhenCoreBankCallThrowsFeignException() {
        when(coreBankingClient.debit(any(), anyString())).thenThrow(org.mockito.Mockito.mock(FeignException.class));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("Core Banking service unavailable", result.getFailureReason());
        verify(billerClient, never()).pay(any(), anyString());
    }

    @Test
    void failsWhenBillerDeclinesAndKeepsBothReferences() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString())).thenReturn(
                new BillerPaymentResponse("BILL-DECLINED", "FAILED", "Biller rejected payment"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertEquals("BILL-DECLINED", result.getBillerReference());
        assertEquals("Biller rejected payment", result.getFailureReason());
    }

    @Test
    void reversesDebitWhenBillerDeclines() {
        when(coreBankingClient.debit(any(), anyString()))
                .thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString()))
                .thenReturn(new BillerPaymentResponse("BILL-DECLINED", "FAILED", "Biller rejected payment"));
        when(coreBankingClient.reverse(any(), anyString()))
                .thenReturn(new CoreBankReversalResponse("REV-1", "SUCCESS", null));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertEquals("BILL-DECLINED", result.getBillerReference());
        assertEquals("REV-1", result.getReversalReference());
        assertEquals("Biller rejected payment", result.getFailureReason());
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(coreBankingClient).reverse(any(), key.capture());
        assertEquals(result.getId() + "-reversal", key.getValue());
    }

    @Test
    void leavesFailedReversalPendingForReconciliation() {
        when(coreBankingClient.debit(any(), anyString()))
                .thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString()))
                .thenReturn(new BillerPaymentResponse(null, "FAILED", "Biller rejected payment"));
        when(coreBankingClient.reverse(any(), anyString()))
                .thenReturn(new CoreBankReversalResponse("REV-UNCONFIRMED", "FAILED", "Reversal rejected"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.REVERSAL_PENDING, result.getStatus());
        assertNull(result.getReversalReference());
        assertEquals("Biller rejected payment; reversal pending: Reversal rejected", result.getFailureReason());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    void usesDefaultMessageWhenBillerDeclinesWithoutUsefulMessage() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString())).thenReturn(new BillerPaymentResponse(null, "FAILED", "  "));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("Biller payment failed", result.getFailureReason());
    }

    @Test
    void failsWhenBillerReturnsNull() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString())).thenReturn(null);

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertNull(result.getBillerReference());
        assertEquals("Biller did not return a response", result.getFailureReason());
    }

    @Test
    void failsWhenBillerReportsSuccessWithoutReference() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString())).thenReturn(new BillerPaymentResponse(null, "SUCCESS", null));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertEquals("Biller returned SUCCESS without a reference", result.getFailureReason());
    }

    @Test
    void failsWhenBillerReturnsBlankReference() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString())).thenReturn(new BillerPaymentResponse("", "SUCCESS", null));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("", result.getBillerReference());
        assertEquals("Biller returned SUCCESS without a reference", result.getFailureReason());
    }

    @Test
    void failsWhenBillerCallThrowsFeignException() {
        when(coreBankingClient.debit(any(), anyString())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS", null));
        when(billerClient.pay(any(), anyString())).thenThrow(org.mockito.Mockito.mock(FeignException.class));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertNull(result.getBillerReference());
        assertEquals("Biller service unavailable", result.getFailureReason());
    }

    @Test
    void rejectsDuplicateOrderBeforeCallingExternalServices() {
        when(repository.existsByOrderId("INV-12345")).thenReturn(true);

        assertThrows(DuplicateOrderException.class, () -> service.create(request("VA")));

        verify(repository, never()).save(any());
        verify(coreBankingClient, never()).debit(any(), anyString());
        verify(billerClient, never()).pay(any(), anyString());
        verify(eventPublisher, never()).publish(any());
    }

    @Test
    void retrievesExistingPayment() {
        PaymentTransaction transaction = transaction();
        when(repository.findById(transaction.getId())).thenReturn(Optional.of(transaction));

        PaymentTransaction result = service.getById(transaction.getId());

        assertEquals(transaction, result);
    }

    @Test
    void throwsWhenPaymentDoesNotExist() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.empty());

        assertThrows(PaymentNotFoundException.class, () -> service.getById(id));
    }

    private CreatePaymentRequest request(String paymentMethod) {
        return new CreatePaymentRequest("INV-12345", PaymentChannel.MOBILE_BANKING,
                new BigDecimal("250000.00"), "1234567890", "IDR", paymentMethod);
    }

    private PaymentTransaction transaction() {
        return new PaymentTransaction("INV-12345", PaymentChannel.MOBILE_BANKING,
                new BigDecimal("250000.00"), "1234567890", "IDR", "VA");
    }
}
