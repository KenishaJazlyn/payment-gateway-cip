package com.kenisha.payment_gateway.integration.corebank.dto;

import java.math.BigDecimal;

public record CoreBankDebitRequest(String account, BigDecimal amount) {
}
