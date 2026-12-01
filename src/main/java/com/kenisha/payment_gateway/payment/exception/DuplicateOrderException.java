package com.kenisha.payment_gateway.payment.exception;

public class DuplicateOrderException extends RuntimeException {
    public DuplicateOrderException(String orderId) {
        super("A payment transaction already exists for orderId: " + orderId);
    }
}
