package com.kenisha.payment_gateway.integration.corebank.dto;

public record CoreBankReversalResponse(String reversalReference, String status, String message) {
}
