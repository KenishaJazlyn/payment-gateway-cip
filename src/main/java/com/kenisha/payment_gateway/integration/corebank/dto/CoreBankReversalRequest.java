package com.kenisha.payment_gateway.integration.corebank.dto;

import java.math.BigDecimal;

public record CoreBankReversalRequest(String account, BigDecimal amount, String corebankReference) {
}
