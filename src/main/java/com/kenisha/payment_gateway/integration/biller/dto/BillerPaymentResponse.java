package com.kenisha.payment_gateway.integration.biller.dto;

public record BillerPaymentResponse(String billerReference, String status, String message) {
}
