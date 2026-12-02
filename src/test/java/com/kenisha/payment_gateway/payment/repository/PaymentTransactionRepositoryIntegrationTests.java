package com.kenisha.payment_gateway.payment.repository;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import com.kenisha.payment_gateway.payment.model.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:payment-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
class PaymentTransactionRepositoryIntegrationTests {

    @Autowired
    private PaymentTransactionRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void flywaySchemaPersistsAndRetrievesPaymentAndReferences() {
        PaymentTransaction transaction = transaction("INV-PERSIST-1");
        transaction.recordCorebankReference("CB-PERSIST-1");
        transaction.markSuccessful("CB-PERSIST-1", "BILL-PERSIST-1");

        PaymentTransaction saved = repository.saveAndFlush(transaction);
        PaymentTransaction found = repository.findById(saved.getId()).orElseThrow();

        assertEquals(PaymentStatus.SUCCESS, found.getStatus());
        assertEquals("CB-PERSIST-1", found.getCorebankReference());
        assertEquals("BILL-PERSIST-1", found.getBillerReference());
        assertEquals("IDR", found.getCurrency());
        assertNotNull(found.getCreatedAt());
        assertNotNull(found.getUpdatedAt());
        assertEquals(found.getId(), repository.findByOrderId("INV-PERSIST-1").orElseThrow().getId());
        assertTrue(repository.existsByOrderId("INV-PERSIST-1"));
        assertTrue(!repository.existsByOrderId("missing-order"));
    }

    @Test
    void persistsFailureReasonForLaterStatusLookup() {
        PaymentTransaction transaction = transaction("INV-FAILED-1");
        transaction.markFailed("CB-FAILED-1", null, "Insufficient balance");

        PaymentTransaction saved = repository.saveAndFlush(transaction);
        PaymentTransaction found = repository.findById(saved.getId()).orElseThrow();

        assertEquals(PaymentStatus.FAILED, found.getStatus());
        assertEquals("Insufficient balance", found.getFailureReason());
        assertEquals("CB-FAILED-1", found.getCorebankReference());
    }

    @Test
    void persistsReversalPendingForReconciliation() {
        PaymentTransaction transaction = transaction("INV-REVERSAL-PENDING-1");
        transaction.markReversalPending("Biller failed; reversal pending");

        PaymentTransaction saved = repository.saveAndFlush(transaction);
        PaymentTransaction found = repository.findById(saved.getId()).orElseThrow();

        assertEquals(PaymentStatus.REVERSAL_PENDING, found.getStatus());
        assertEquals("Biller failed; reversal pending", found.getFailureReason());
        assertNull(found.getReversalReference());
    }

    @Test
    void databaseAppliesDefaultCurrencyAndTimestampValues() {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO payment_transactions
                    (id, order_id, channel, amount, account, payment_method, status)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, "INV-DEFAULT-1", "ATM", new BigDecimal("100.00"),
                "1234567890", "VA", "PENDING");

        PaymentTransaction found = repository.findById(id).orElseThrow();

        assertEquals("IDR", found.getCurrency());
        assertNotNull(found.getCreatedAt());
        assertNotNull(found.getUpdatedAt());
    }

    @Test
    void databaseEnforcesUniqueOrderId() {
        repository.saveAndFlush(transaction("INV-UNIQUE-1"));

        assertThrows(DataIntegrityViolationException.class,
                () -> repository.saveAndFlush(transaction("INV-UNIQUE-1")));
    }

    private PaymentTransaction transaction(String orderId) {
        return new PaymentTransaction(orderId, PaymentChannel.INTERNET_BANKING,
                new BigDecimal("100.00"), "1234567890", null, "VA");
    }
}
