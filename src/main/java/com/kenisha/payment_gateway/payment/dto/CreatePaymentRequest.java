package com.kenisha.payment_gateway.payment.dto;

import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

@Schema(name = "CreatePaymentRequest", description = "Payment request submitted by a channel.")
public record CreatePaymentRequest(
        @Schema(description = "Unique client order identifier", example = "INV-12345", maxLength = 100)
        @NotBlank @Size(max = 100) String orderId,
        @Schema(description = "Channel originating the payment", example = "MOBILE_BANKING")
        @NotNull PaymentChannel channel,
        @Schema(description = "Positive payment amount with up to two decimal places", example = "250000.00", minimum = "0.01")
        @NotNull @DecimalMin("0.01") @Digits(integer = 17, fraction = 2) BigDecimal amount,
        @Schema(description = "Account to debit; required by the Core Banking API", example = "1234567890", maxLength = 64)
        @NotBlank @Size(max = 64) String account,
        @Schema(description = "Three-letter uppercase ISO currency code; defaults to IDR", example = "IDR", defaultValue = "IDR", pattern = "[A-Z]{3}")
        @Pattern(regexp = "[A-Z]{3}") String currency,
        @Schema(description = "Payment method used for the biller request", example = "VIRTUAL_ACCOUNT", maxLength = 64)
        @NotBlank @Size(max = 64) String paymentMethod
) {
}
