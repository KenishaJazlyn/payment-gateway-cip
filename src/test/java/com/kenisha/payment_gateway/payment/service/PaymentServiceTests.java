package com.kenisha.payment_gateway.payment.service;

import com.kenisha.payment_gateway.integration.biller.client.BillerClient;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentRequest;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentResponse;
import com.kenisha.payment_gateway.integration.corebank.client.CoreBankingClient;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitRequest;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitResponse;
import com.kenisha.payment_gateway.payment.dto.CreatePaymentRequest;
import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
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
    private CoreBankingClient coreBankingClient;

    @Mock
    private BillerClient billerClient;

    private PaymentService service;

    @BeforeEach
    void setUp() {
        service = new PaymentService(repository, coreBankingClient, billerClient);
        lenient().when(repository.save(any(PaymentTransaction.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createsSuccessfulPaymentAndMapsVirtualAccountMethod() {
        when(coreBankingClient.debit(any(CoreBankDebitRequest.class)))
                .thenReturn(new CoreBankDebitResponse("CB-1", "success"));
        when(billerClient.pay(any(BillerPaymentRequest.class)))
                .thenReturn(new BillerPaymentResponse("BILL-1", "SUCCESS"));

        PaymentTransaction result = service.create(request("VIRTUAL_ACCOUNT"));

        assertEquals(PaymentStatus.SUCCESS, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertEquals("BILL-1", result.getBillerReference());
        ArgumentCaptor<CoreBankDebitRequest> debit = ArgumentCaptor.forClass(CoreBankDebitRequest.class);
        ArgumentCaptor<BillerPaymentRequest> biller = ArgumentCaptor.forClass(BillerPaymentRequest.class);
        verify(coreBankingClient).debit(debit.capture());
        verify(billerClient).pay(biller.capture());
        assertEquals("1234567890", debit.getValue().account());
        assertEquals(new BigDecimal("250000.00"), debit.getValue().amount());
        assertEquals("INV-12345", biller.getValue().orderId());
        assertEquals(new BigDecimal("250000.00"), biller.getValue().amount());
        assertEquals("VA", biller.getValue().paymentMethod());
        InOrder order = inOrder(repository, coreBankingClient, billerClient);
        order.verify(repository).save(any(PaymentTransaction.class));
        order.verify(coreBankingClient).debit(any(CoreBankDebitRequest.class));
        order.verify(repository).save(any(PaymentTransaction.class));
        order.verify(billerClient).pay(any(BillerPaymentRequest.class));
        order.verify(repository).save(any(PaymentTransaction.class));
    }

    @Test
    void passesOtherPaymentMethodsThroughToBiller() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS"));
        when(billerClient.pay(any())).thenReturn(new BillerPaymentResponse("BILL-1", "SUCCESS"));

        service.create(request("CREDIT_CARD"));

        ArgumentCaptor<BillerPaymentRequest> biller = ArgumentCaptor.forClass(BillerPaymentRequest.class);
        verify(billerClient).pay(biller.capture());
        assertEquals("CREDIT_CARD", biller.getValue().paymentMethod());
    }

    @Test
    void preservesAlreadyAbbreviatedVirtualAccountMethod() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS"));
        when(billerClient.pay(any())).thenReturn(new BillerPaymentResponse("BILL-1", "SUCCESS"));

        service.create(request("va"));

        ArgumentCaptor<BillerPaymentRequest> biller = ArgumentCaptor.forClass(BillerPaymentRequest.class);
        verify(billerClient).pay(biller.capture());
        assertEquals("VA", biller.getValue().paymentMethod());
    }

    @Test
    void failsAndSkipsBillerWhenCoreBankDeclines() {
        when(coreBankingClient.debit(any()))
                .thenReturn(new CoreBankDebitResponse("CB-DECLINED", "FAILED"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-DECLINED", result.getCorebankReference());
        assertEquals(2L, org.mockito.Mockito.mockingDetails(repository).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("save")).count());
        verify(billerClient, never()).pay(any());
    }

    @Test
    void failsWhenCoreBankReturnsNull() {
        when(coreBankingClient.debit(any())).thenReturn(null);

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertNull(result.getCorebankReference());
        verify(billerClient, never()).pay(any());
    }

    @Test
    void failsWhenCoreBankReportsSuccessWithoutReference() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse(null, "SUCCESS"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        verify(billerClient, never()).pay(any());
    }

    @Test
    void failsWhenCoreBankReturnsBlankReference() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse("  ", "SUCCESS"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("  ", result.getCorebankReference());
        verify(billerClient, never()).pay(any());
    }

    @Test
    void failsWhenCoreBankCallThrowsFeignException() {
        when(coreBankingClient.debit(any())).thenThrow(org.mockito.Mockito.mock(FeignException.class));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        verify(billerClient, never()).pay(any());
    }

    @Test
    void failsWhenBillerDeclinesAndKeepsBothReferences() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS"));
        when(billerClient.pay(any())).thenReturn(new BillerPaymentResponse("BILL-DECLINED", "FAILED"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertEquals("BILL-DECLINED", result.getBillerReference());
    }

    @Test
    void failsWhenBillerReturnsNull() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS"));
        when(billerClient.pay(any())).thenReturn(null);

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertNull(result.getBillerReference());
    }

    @Test
    void failsWhenBillerReportsSuccessWithoutReference() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS"));
        when(billerClient.pay(any())).thenReturn(new BillerPaymentResponse(null, "SUCCESS"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
    }

    @Test
    void failsWhenBillerReturnsBlankReference() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS"));
        when(billerClient.pay(any())).thenReturn(new BillerPaymentResponse("", "SUCCESS"));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("", result.getBillerReference());
    }

    @Test
    void failsWhenBillerCallThrowsFeignException() {
        when(coreBankingClient.debit(any())).thenReturn(new CoreBankDebitResponse("CB-1", "SUCCESS"));
        when(billerClient.pay(any())).thenThrow(org.mockito.Mockito.mock(FeignException.class));

        PaymentTransaction result = service.create(request("VA"));

        assertEquals(PaymentStatus.FAILED, result.getStatus());
        assertEquals("CB-1", result.getCorebankReference());
        assertNull(result.getBillerReference());
    }

    @Test
    void rejectsDuplicateOrderBeforeCallingExternalServices() {
        when(repository.existsByOrderId("INV-12345")).thenReturn(true);

        assertThrows(DuplicateOrderException.class, () -> service.create(request("VA")));

        verify(repository, never()).save(any());
        verify(coreBankingClient, never()).debit(any());
        verify(billerClient, never()).pay(any());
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
