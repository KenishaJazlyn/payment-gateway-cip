package com.kenisha.payment_gateway.payment.event;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentResultEventPublisherTests {

    private static final String TOPIC = "payment-results-test";

    @Mock
    private KafkaTemplate<String, PaymentResultEvent> kafkaTemplate;

    private PaymentResultEventPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new PaymentResultEventPublisher(kafkaTemplate, TOPIC);
    }

    @Test
    void sendsFinalResultUsingTransactionIdAsMessageKey() {
        PaymentTransaction transaction = successfulTransaction();
        when(kafkaTemplate.send(eq(TOPIC), eq(transaction.getId().toString()), any(PaymentResultEvent.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        publisher.publish(transaction);

        ArgumentCaptor<PaymentResultEvent> event = ArgumentCaptor.forClass(PaymentResultEvent.class);
        verify(kafkaTemplate).send(eq(TOPIC), eq(transaction.getId().toString()), event.capture());
        assertEquals(transaction.getId(), event.getValue().transactionId());
        assertEquals("SUCCESS", event.getValue().status().name());
    }

    @Test
    void doesNotThrowWhenKafkaSendCompletesExceptionally() {
        PaymentTransaction transaction = successfulTransaction();
        CompletableFuture<SendResult<String, PaymentResultEvent>> failedSend = new CompletableFuture<>();
        failedSend.completeExceptionally(new IllegalStateException("broker unavailable"));
        when(kafkaTemplate.send(eq(TOPIC), eq(transaction.getId().toString()), any(PaymentResultEvent.class)))
                .thenReturn(failedSend);

        assertDoesNotThrow(() -> publisher.publish(transaction));
    }

    @Test
    void doesNotThrowWhenKafkaSendFailsSynchronously() {
        PaymentTransaction transaction = successfulTransaction();
        when(kafkaTemplate.send(eq(TOPIC), eq(transaction.getId().toString()), any(PaymentResultEvent.class)))
                .thenThrow(new IllegalStateException("producer unavailable"));

        assertDoesNotThrow(() -> publisher.publish(transaction));
    }

    private PaymentTransaction successfulTransaction() {
        PaymentTransaction transaction = new PaymentTransaction(
                "ORDER-1", PaymentChannel.MOBILE_BANKING, new BigDecimal("100.00"),
                "sensitive-account", "IDR", "VA");
        transaction.markSuccessful("CORE-1", "BILLER-1");
        return transaction;
    }
}
