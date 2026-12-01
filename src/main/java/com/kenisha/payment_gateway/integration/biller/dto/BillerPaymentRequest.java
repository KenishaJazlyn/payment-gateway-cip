package com.kenisha.payment_gateway.integration.biller.dto;

import java.math.BigDecimal;

public record BillerPaymentRequest(String orderId, BigDecimal amount, String paymentMethod) {
}
