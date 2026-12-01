package com.kenisha.payment_gateway.payment.event;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PaymentResultEventTests {

    @Test
    void mapsSuccessfulPaymentToVersionedEventWithoutAccountData() {
        PaymentTransaction transaction = new PaymentTransaction(
                "ORDER-1", PaymentChannel.MOBILE_BANKING, new BigDecimal("100.00"),
                "sensitive-account", "IDR", "VIRTUAL_ACCOUNT");
        transaction.markSuccessful("CORE-1", "BILLER-1");

        PaymentResultEvent event = PaymentResultEvent.from(transaction);

        assertEquals(PaymentResultEvent.CURRENT_SCHEMA_VERSION, event.schemaVersion());
        assertEquals(PaymentResultEvent.EVENT_TYPE, event.eventType());
        assertEquals(transaction.getId(), event.transactionId());
        assertEquals("ORDER-1", event.orderId());
        assertEquals("MOBILE_BANKING", event.channel());
        assertEquals(new BigDecimal("100.00"), event.amount());
        assertEquals("IDR", event.currency());
        assertEquals("SUCCESS", event.status().name());
        assertEquals("CORE-1", event.corebankReference());
        assertEquals("BILLER-1", event.billerReference());
        assertEquals(null, event.message());
        assertNotNull(event.occurredAt());
    }

    @Test
    void mapsFailedPaymentMessageToEvent() {
        PaymentTransaction transaction = new PaymentTransaction(
                "ORDER-2", PaymentChannel.ATM, new BigDecimal("25.50"),
                "sensitive-account", null, "VA");
        transaction.markFailed("CORE-2", null, "Insufficient balance");

        PaymentResultEvent event = PaymentResultEvent.from(transaction);

        assertEquals("FAILED", event.status().name());
        assertEquals("Insufficient balance", event.message());
        assertEquals("IDR", event.currency());
    }

    @Test
    void rejectsPendingPayment() {
        PaymentTransaction transaction = new PaymentTransaction(
                "ORDER-3", PaymentChannel.INTERNET_BANKING, new BigDecimal("1.00"),
                "sensitive-account", "IDR", "CARD");

        assertThrows(IllegalArgumentException.class, () -> PaymentResultEvent.from(transaction));
    }
}
