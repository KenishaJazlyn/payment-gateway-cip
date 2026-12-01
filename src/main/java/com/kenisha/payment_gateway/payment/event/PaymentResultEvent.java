package com.kenisha.payment_gateway.payment.event;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Public event contract emitted when a payment succeeds. */
public record PaymentResultEvent(
        int schemaVersion,
        String eventType,
        UUID transactionId,
        String orderId,
        String channel,
        BigDecimal amount,
        String currency,
        PaymentStatus status,
        String corebankReference,
        String billerReference,
        String occurredAt
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final String EVENT_TYPE = "transaction.success";

    public static PaymentResultEvent from(PaymentTransaction transaction) {
        if (transaction.getStatus() != PaymentStatus.SUCCESS) {
            throw new IllegalArgumentException("A transaction.success event requires a successful payment");
        }

        return new PaymentResultEvent(
                CURRENT_SCHEMA_VERSION,
                EVENT_TYPE,
                transaction.getId(),
                transaction.getOrderId(),
                transaction.getChannel().name(),
                transaction.getAmount(),
                transaction.getCurrency(),
                transaction.getStatus(),
                transaction.getCorebankReference(),
                transaction.getBillerReference(),
                Instant.now().toString()
        );
    }
}
