package com.kenisha.payment_gateway.payment.entity;

import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "payment_transactions", uniqueConstraints = {
        @UniqueConstraint(name = "uk_payment_transactions_order_id", columnNames = "order_id")
})
public class PaymentTransaction {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "order_id", nullable = false, length = 100)
    private String orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 32)
    private PaymentChannel channel;

    @Column(name = "amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "account", nullable = false, length = 64)
    private String account;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "IDR";

    @Column(name = "payment_method", nullable = false, length = 64)
    private String paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private PaymentStatus status;

    @Column(name = "corebank_reference", length = 100)
    private String corebankReference;

    @Column(name = "biller_reference", length = 100)
    private String billerReference;

    @Column(name = "reversal_reference", length = 100)
    private String reversalReference;

    @Column(name = "failure_reason", length = 255)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public PaymentTransaction(String orderId, PaymentChannel channel, BigDecimal amount,
            String account, String currency, String paymentMethod) {
        this.id = UUID.randomUUID();
        this.orderId = orderId;
        this.channel = channel;
        this.amount = amount;
        this.account = account;
        this.currency = currency == null || currency.isBlank() ? "IDR" : currency;
        this.paymentMethod = paymentMethod;
        this.status = PaymentStatus.PENDING;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public void markFailed(String corebankReference, String billerReference, String failureReason) {
        this.status = PaymentStatus.FAILED;
        this.corebankReference = corebankReference;
        this.billerReference = billerReference;
        this.failureReason = failureReason;
    }

    public void markSuccessful(String corebankReference, String billerReference) {
        this.status = PaymentStatus.SUCCESS;
        this.corebankReference = corebankReference;
        this.billerReference = billerReference;
        this.failureReason = null;
    }

    public void recordCorebankReference(String corebankReference) {
        this.corebankReference = corebankReference;
    }

    public void markReversalPending(String failureReason) {
        this.status = PaymentStatus.REVERSAL_PENDING;
        this.failureReason = failureReason;
    }

    public void recordReversal(String reversalReference, String failureReason) {
        this.reversalReference = reversalReference;
        this.failureReason = failureReason;
        this.status = reversalReference == null || reversalReference.isBlank()
                ? PaymentStatus.REVERSAL_PENDING : PaymentStatus.FAILED;
    }
}
