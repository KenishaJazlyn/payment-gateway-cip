package com.kenisha.payment_gateway.payment.event;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.kenisha.payment_gateway.integration.biller.client.BillerClient;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentResponse;
import com.kenisha.payment_gateway.integration.corebank.client.CoreBankingClient;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitResponse;
import com.kenisha.payment_gateway.payment.dto.CreatePaymentRequest;
import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import com.kenisha.payment_gateway.payment.service.PaymentService;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:payment-event-kafka-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:8180/realms/payment-gateway",
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:8180/realms/payment-gateway/protocol/openid-connect/certs"
})
@EmbeddedKafka(
        partitions = 1,
        topics = "payment-results",
        bootstrapServersProperty = "spring.kafka.bootstrap-servers"
)
class PaymentResultEventKafkaIntegrationTests {

    private static final String TOPIC = "payment-results";

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private EmbeddedKafkaBroker embeddedKafka;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private CoreBankingClient coreBankingClient;

    @MockitoBean
    private BillerClient billerClient;

    @Test
    void publishesSuccessAndFailureEventsAfterPaymentIsFinalized() throws Exception {
        Map<String, Object> consumerProperties = KafkaTestUtils.consumerProps(
                embeddedKafka, "payment-result-integration-test", false);
        consumerProperties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProperties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProperties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<String, String>(consumerProperties)
                .createConsumer()) {
            embeddedKafka.consumeFromAnEmbeddedTopic(consumer, TOPIC);

            when(coreBankingClient.debit(any()))
                    .thenReturn(new CoreBankDebitResponse("CB-SUCCESS", "SUCCESS", null))
                    .thenReturn(new CoreBankDebitResponse("CB-FAILED", "FAILED", "Insufficient balance"));
            when(billerClient.pay(any())).thenReturn(new BillerPaymentResponse("BILL-SUCCESS", "SUCCESS", null));

            var success = paymentService.create(request("ORDER-KAFKA-SUCCESS"));
            var failure = paymentService.create(request("ORDER-KAFKA-FAILED"));

            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (records.size() < 2 && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(250)).forEach(records::add);
            }

            assertEquals(2, records.size());
            JsonNode successEvent = eventForTransaction(records, success.getId().toString());
            JsonNode failureEvent = eventForTransaction(records, failure.getId().toString());

            assertEquals(1, successEvent.get("schemaVersion").asInt());
            assertEquals("PaymentFinalized", successEvent.get("eventType").asText());
            assertEquals("SUCCESS", successEvent.get("status").asText());
            assertEquals("FAILED", failureEvent.get("status").asText());
            assertEquals("Insufficient balance", failureEvent.get("message").asText());
            assertFalse(successEvent.has("account"));
            assertFalse(failureEvent.has("account"));
            assertTrue(successEvent.hasNonNull("occurredAt"));
        }
    }

    private JsonNode eventForTransaction(List<ConsumerRecord<String, String>> records, String transactionId)
            throws Exception {
        ConsumerRecord<String, String> record = records.stream()
                .filter(candidate -> transactionId.equals(candidate.key()))
                .findFirst()
                .orElseThrow();
        return objectMapper.readTree(record.value());
    }

    private CreatePaymentRequest request(String orderId) {
        return new CreatePaymentRequest(orderId, PaymentChannel.MOBILE_BANKING,
                new BigDecimal("100.00"), "1234567890", "IDR", "VA");
    }
}
