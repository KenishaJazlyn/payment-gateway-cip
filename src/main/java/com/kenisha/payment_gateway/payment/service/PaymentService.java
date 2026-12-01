package com.kenisha.payment_gateway.payment.service;

import com.kenisha.payment_gateway.payment.dto.CreatePaymentRequest;
import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.exception.DuplicateOrderException;
import com.kenisha.payment_gateway.payment.exception.PaymentNotFoundException;
import com.kenisha.payment_gateway.payment.repository.PaymentTransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class PaymentService {

    private final PaymentTransactionRepository repository;

    public PaymentService(PaymentTransactionRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public PaymentTransaction create(CreatePaymentRequest request) {
        if (repository.existsByOrderId(request.orderId())) {
            throw new DuplicateOrderException(request.orderId());
        }

        PaymentTransaction transaction = new PaymentTransaction(
                request.orderId(),
                request.channel(),
                request.amount(),
                request.account(),
                request.currency(),
                request.paymentMethod()
        );
        return repository.save(transaction);
    }

    @Transactional(readOnly = true)
    public PaymentTransaction getById(UUID id) {
        return repository.findById(id).orElseThrow(() -> new PaymentNotFoundException(id));
    }
}
