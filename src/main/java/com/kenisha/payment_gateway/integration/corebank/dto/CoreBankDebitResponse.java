package com.kenisha.payment_gateway.integration.corebank.dto;

public record CoreBankDebitResponse(String corebankReference, String status, String message) {
}
