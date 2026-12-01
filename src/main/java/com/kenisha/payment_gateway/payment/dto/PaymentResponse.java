package com.kenisha.payment_gateway.payment.dto;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;

import java.util.UUID;

public record PaymentResponse(
        UUID transactionId,
        String orderId,
        PaymentStatus status,
        String corebankReference,
        String billerReference
) {
    public static PaymentResponse from(PaymentTransaction transaction) {
        return new PaymentResponse(
                transaction.getId(),
                transaction.getOrderId(),
                transaction.getStatus(),
                transaction.getCorebankReference(),
                transaction.getBillerReference()
        );
    }
}
