package com.kenisha.payment_gateway.payment.dto;

import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record CreatePaymentRequest(
        @NotBlank @Size(max = 100) String orderId,
        @NotNull PaymentChannel channel,
        @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal amount,
        @NotBlank @Size(max = 64) String account,
        @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotBlank @Size(max = 64) String paymentMethod
) {
}
