package com.kenisha.payment_gateway.payment.entity;

import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentTransactionTests {

    @Test
    void constructorSetsPaymentFieldsAndDefaultsCurrency() {
        PaymentTransaction transaction = transaction(null);

        assertNotNull(transaction.getId());
        assertEquals("INV-12345", transaction.getOrderId());
        assertEquals(PaymentChannel.MOBILE_BANKING, transaction.getChannel());
        assertEquals(new BigDecimal("250000.00"), transaction.getAmount());
        assertEquals("1234567890", transaction.getAccount());
        assertEquals("IDR", transaction.getCurrency());
        assertEquals("VIRTUAL_ACCOUNT", transaction.getPaymentMethod());
        assertEquals(PaymentStatus.PENDING, transaction.getStatus());
        assertNull(transaction.getCorebankReference());
        assertNull(transaction.getBillerReference());
        assertNull(transaction.getReversalReference());
        assertNull(transaction.getFailureReason());
        assertNull(transaction.getCreatedAt());
        assertNull(transaction.getUpdatedAt());
    }

    @Test
    void constructorDefaultsBlankCurrencyAndPreservesProvidedCurrency() {
        assertEquals("IDR", transaction(" ").getCurrency());
        assertEquals("USD", transaction("USD").getCurrency());
    }

    @Test
    void prePersistCreatesMissingIdAndTimestampsButPreservesExistingCreationTime() throws Exception {
        PaymentTransaction transaction = transaction("IDR");
        Field idField = PaymentTransaction.class.getDeclaredField("id");
        idField.setAccessible(true);
        idField.set(transaction, null);

        Instant fixedCreationTime = Instant.parse("2024-01-01T00:00:00Z");
        Field createdAtField = PaymentTransaction.class.getDeclaredField("createdAt");
        createdAtField.setAccessible(true);
        createdAtField.set(transaction, fixedCreationTime);

        transaction.onCreate();

        assertNotNull(transaction.getId());
        assertEquals(fixedCreationTime, transaction.getCreatedAt());
        assertNotNull(transaction.getUpdatedAt());
        assertTrue(!transaction.getUpdatedAt().isBefore(fixedCreationTime));

        UUID id = transaction.getId();
        transaction.onCreate();
        assertEquals(id, transaction.getId());
        assertEquals(fixedCreationTime, transaction.getCreatedAt());
    }

    @Test
    void prePersistSetsCreationTimestampWhenItIsMissing() {
        PaymentTransaction transaction = transaction("IDR");

        transaction.onCreate();

        assertNotNull(transaction.getCreatedAt());
        assertNotNull(transaction.getUpdatedAt());
    }

    @Test
    void preUpdateRefreshesUpdatedTimestamp() throws Exception {
        PaymentTransaction transaction = transaction("IDR");
        Instant oldUpdatedAt = Instant.parse("2024-01-01T00:00:00Z");
        Field updatedAtField = PaymentTransaction.class.getDeclaredField("updatedAt");
        updatedAtField.setAccessible(true);
        updatedAtField.set(transaction, oldUpdatedAt);

        transaction.onUpdate();

        assertTrue(transaction.getUpdatedAt().isAfter(oldUpdatedAt));
    }

    @Test
    void supportsPaymentStatusTransitionsAndReferences() {
        PaymentTransaction transaction = transaction("IDR");
        transaction.recordCorebankReference("CB-1");
        assertEquals("CB-1", transaction.getCorebankReference());

        transaction.markFailed("CB-2", "BILL-2", "Insufficient balance");
        assertEquals(PaymentStatus.FAILED, transaction.getStatus());
        assertEquals("CB-2", transaction.getCorebankReference());
        assertEquals("BILL-2", transaction.getBillerReference());
        assertEquals("Insufficient balance", transaction.getFailureReason());

        transaction.markSuccessful("CB-3", "BILL-3");
        assertEquals(PaymentStatus.SUCCESS, transaction.getStatus());
        assertEquals("CB-3", transaction.getCorebankReference());
        assertEquals("BILL-3", transaction.getBillerReference());
        assertNull(transaction.getFailureReason());

        transaction.markReversalPending("Biller unavailable; reversal pending");
        assertEquals(PaymentStatus.REVERSAL_PENDING, transaction.getStatus());
        transaction.recordReversal("REV-1", "Biller unavailable; debit reversed");
        assertEquals(PaymentStatus.FAILED, transaction.getStatus());
        assertEquals("REV-1", transaction.getReversalReference());
        transaction.recordReversal(null, "Reversal needs reconciliation");
        assertEquals(PaymentStatus.REVERSAL_PENDING, transaction.getStatus());
    }

    private PaymentTransaction transaction(String currency) {
        return new PaymentTransaction("INV-12345", PaymentChannel.MOBILE_BANKING,
                new BigDecimal("250000.00"), "1234567890", currency, "VIRTUAL_ACCOUNT");
    }
}
