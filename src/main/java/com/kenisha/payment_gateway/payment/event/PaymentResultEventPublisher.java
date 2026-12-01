package com.kenisha.payment_gateway.payment.event;

import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class PaymentResultEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(PaymentResultEventPublisher.class);

    private final KafkaTemplate<String, PaymentResultEvent> kafkaTemplate;
    private final String topic;

    public PaymentResultEventPublisher(
            KafkaTemplate<String, PaymentResultEvent> kafkaTemplate,
            @Value("${payment.kafka.payment-result-topic}") String topic) {
        this.kafkaTemplate = kafkaTemplate;
        this.topic = topic;
    }

    public void publish(PaymentTransaction transaction) {
        PaymentResultEvent event = PaymentResultEvent.from(transaction);
        String key = event.transactionId().toString();

        try {
            kafkaTemplate.send(topic, key, event).whenComplete((result, exception) -> {
                if (exception != null) {
                    log.error("Could not publish payment result event for transaction {}", key, exception);
                } else {
                    log.debug("Published payment result event for transaction {}", key);
                }
            });
        } catch (RuntimeException exception) {
            // Kafka is an optional downstream; a broker failure must not change the payment result.
            log.error("Could not submit payment result event for transaction {}", key, exception);
        }
    }
}
