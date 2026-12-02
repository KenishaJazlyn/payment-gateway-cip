package com.kenisha.payment_gateway.payment.dto;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.UUID;

@Schema(name = "PaymentResponse", description = "Processing result for a payment transaction.")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PaymentResponse(
        @Schema(description = "Gateway transaction identifier", example = "5b6fce4d-1cf9-4bc5-b125-483262a623b3")
        UUID transactionId,
        @Schema(example = "INV-12345")
        String orderId,
        @Schema(description = "Final payment result", example = "SUCCESS")
        PaymentStatus status,
        @Schema(description = "Reason for a failed payment; omitted for successful transactions", example = "Insufficient balance", maxLength = 255)
        String message,
        @Schema(example = "CB123456789")
        String corebankReference,
        @Schema(example = "BILLER987654321")
        String billerReference,
        String reversalReference
) {
    public static PaymentResponse from(PaymentTransaction transaction) {
        return new PaymentResponse(
                transaction.getId(),
                transaction.getOrderId(),
                transaction.getStatus(),
                transaction.getFailureReason(),
                transaction.getCorebankReference(),
                transaction.getBillerReference(),
                transaction.getReversalReference()
        );
    }
}
