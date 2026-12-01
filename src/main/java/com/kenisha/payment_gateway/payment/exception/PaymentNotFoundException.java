package com.kenisha.payment_gateway.payment.exception;

import java.util.UUID;

public class PaymentNotFoundException extends RuntimeException {
    public PaymentNotFoundException(UUID id) {
        super("Payment transaction not found: " + id);
    }
}
