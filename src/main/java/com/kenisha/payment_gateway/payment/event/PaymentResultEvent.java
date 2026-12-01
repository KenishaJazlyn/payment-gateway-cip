package com.kenisha.payment_gateway.payment.event;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Public event contract emitted after a payment reaches a terminal state. */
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
        String message,
        String occurredAt
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
    public static final String EVENT_TYPE = "PaymentFinalized";

    public static PaymentResultEvent from(PaymentTransaction transaction) {
        if (transaction.getStatus() == PaymentStatus.PENDING) {
            throw new IllegalArgumentException("A payment result event requires a final payment status");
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
                transaction.getFailureReason(),
                Instant.now().toString()
        );
    }
}
