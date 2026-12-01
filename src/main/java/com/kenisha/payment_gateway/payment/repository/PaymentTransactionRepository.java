package com.kenisha.payment_gateway.payment.repository;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface PaymentTransactionRepository extends JpaRepository<PaymentTransaction, UUID> {

    Optional<PaymentTransaction> findByOrderId(String orderId);

    boolean existsByOrderId(String orderId);
}
