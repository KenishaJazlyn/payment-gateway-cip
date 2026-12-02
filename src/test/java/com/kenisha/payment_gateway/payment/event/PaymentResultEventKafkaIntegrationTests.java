package com.kenisha.payment_gateway.payment.event;

import com.kenisha.payment_gateway.integration.biller.client.BillerClient;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentResponse;
import com.kenisha.payment_gateway.integration.corebank.client.CoreBankingClient;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitResponse;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:payment-event-kafka-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:8180/realms/payment-gateway",
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:8180/realms/payment-gateway/protocol/openid-connect/certs"
})
@AutoConfigureMockMvc
@EmbeddedKafka(
        partitions = 1,
        topics = "payment-results",
        bootstrapServersProperty = "spring.kafka.bootstrap-servers"
)
class PaymentResultEventKafkaIntegrationTests {

    private static final String TOPIC = "payment-results";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EmbeddedKafkaBroker embeddedKafka;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private CoreBankingClient coreBankingClient;

    @MockitoBean
    private BillerClient billerClient;

    @Test
    void publishesOnlyTransactionSuccessEventsThroughThePaymentApi() throws Exception {
        Map<String, Object> consumerProperties = KafkaTestUtils.consumerProps(
                embeddedKafka, "payment-result-integration-test", false);
        consumerProperties.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProperties.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumerProperties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

        try (Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<String, String>(consumerProperties)
                .createConsumer()) {
            embeddedKafka.consumeFromAnEmbeddedTopic(consumer, TOPIC);

            when(coreBankingClient.debit(any(), anyString()))
                    .thenReturn(new CoreBankDebitResponse("CB-SUCCESS", "SUCCESS", null))
                    .thenReturn(new CoreBankDebitResponse("CB-FAILED", "FAILED", "Insufficient balance"));
            when(billerClient.pay(any(), anyString())).thenReturn(new BillerPaymentResponse("BILL-SUCCESS", "SUCCESS", null));

            String successId = createPayment("ORDER-KAFKA-SUCCESS", "SUCCESS", null);
            String failureId = createPayment("ORDER-KAFKA-FAILED", "FAILED", "Insufficient balance");

            mockMvc.perform(get("/api/payments/{id}", successId).with(jwt()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("SUCCESS"));
            mockMvc.perform(get("/api/payments/{id}", failureId).with(jwt()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("FAILED"))
                    .andExpect(jsonPath("$.message").value("Insufficient balance"));

            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (records.isEmpty() && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(250)).forEach(records::add);
            }

            assertEquals(1, records.size());
            ConsumerRecord<String, String> record = records.getFirst();
            JsonNode event = objectMapper.readTree(record.value());
            assertEquals(successId, record.key());
            assertEquals(1, event.get("schemaVersion").asInt());
            assertEquals("transaction.success", event.get("eventType").asText());
            assertEquals("SUCCESS", event.get("status").asText());
            assertFalse(event.has("account"));
            assertFalse(event.has("message"));
            assertTrue(event.hasNonNull("occurredAt"));
            assertTrue(consumer.poll(Duration.ofMillis(500)).isEmpty(),
                    "failed payment must not publish a transaction.success event");
        }
    }

    private String createPayment(String orderId, String expectedStatus, String expectedMessage) throws Exception {
        var response = mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(paymentRequest(orderId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value(expectedStatus));
        if (expectedMessage == null) {
            response.andExpect(jsonPath("$.message").doesNotExist());
        } else {
            response.andExpect(jsonPath("$.message").value(expectedMessage));
        }
        MvcResult result = response.andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("transactionId").asText();
    }

    private String paymentRequest(String orderId) {
        return """
                {"orderId":"%s","channel":"MOBILE_BANKING","amount":100.00,
                 "account":"1234567890","currency":"IDR","paymentMethod":"VA"}
                """.formatted(orderId);
    }
}
