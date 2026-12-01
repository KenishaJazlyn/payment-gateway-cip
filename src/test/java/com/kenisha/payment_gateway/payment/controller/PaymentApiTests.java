package com.kenisha.payment_gateway.payment.controller;

import com.kenisha.payment_gateway.common.exception.GlobalExceptionHandler;
import com.kenisha.payment_gateway.payment.dto.CreatePaymentRequest;
import com.kenisha.payment_gateway.payment.entity.PaymentTransaction;
import com.kenisha.payment_gateway.payment.exception.DuplicateOrderException;
import com.kenisha.payment_gateway.payment.exception.PaymentNotFoundException;
import com.kenisha.payment_gateway.payment.model.PaymentChannel;
import com.kenisha.payment_gateway.payment.service.PaymentService;
import com.kenisha.payment_gateway.security.SecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PaymentController.class, properties = {
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:8180/realms/payment-gateway",
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:8180/realms/payment-gateway/protocol/openid-connect/certs"
})
@Import({SecurityConfiguration.class, GlobalExceptionHandler.class})
class PaymentApiTests {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PaymentService paymentService;

    @MockitoBean
    private JwtDecoder jwtDecoder;

    @Test
    void rejectsRequestsWithoutBearerToken() throws Exception {
        mockMvc.perform(get("/api/payments/{id}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());

        verify(paymentService, never()).getById(any());
    }

    @Test
    void rejectsInvalidBearerToken() throws Exception {
        when(jwtDecoder.decode("invalid-token")).thenThrow(new BadJwtException("Invalid token"));

        mockMvc.perform(get("/api/payments/{id}", UUID.randomUUID())
                        .header("Authorization", "Bearer invalid-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void acceptsValidJwtAndCreatesPaymentWithoutCsrfToken() throws Exception {
        when(paymentService.create(any(CreatePaymentRequest.class))).thenAnswer(invocation -> {
            CreatePaymentRequest request = invocation.getArgument(0);
            return new PaymentTransaction(request.orderId(), request.channel(), request.amount(),
                    request.account(), request.currency(), request.paymentMethod());
        });

        mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.transactionId").isNotEmpty())
                .andExpect(jsonPath("$.orderId").value("INV-12345"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.corebankReference").doesNotExist())
                .andExpect(jsonPath("$.billerReference").doesNotExist());
    }

    @Test
    void getsPaymentStatusById() throws Exception {
        UUID id = UUID.randomUUID();
        PaymentTransaction transaction = transaction();
        when(paymentService.getById(id)).thenReturn(transaction);

        mockMvc.perform(get("/api/payments/{id}", id).with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value("INV-12345"))
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void includesFailureMessageInPaymentResponse() throws Exception {
        PaymentTransaction failed = transaction();
        failed.markFailed("CB-DECLINED", null, "Insufficient balance");
        when(paymentService.create(any(CreatePaymentRequest.class))).thenReturn(failed);

        mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.message").value("Insufficient balance"))
                .andExpect(jsonPath("$.corebankReference").value("CB-DECLINED"))
                .andExpect(jsonPath("$.billerReference").doesNotExist());
    }

    @Test
    void returnsPersistedFailureMessageFromStatusLookup() throws Exception {
        UUID id = UUID.randomUUID();
        PaymentTransaction failed = transaction();
        failed.markFailed("CB-DECLINED", null, "Insufficient balance");
        when(paymentService.getById(id)).thenReturn(failed);

        mockMvc.perform(get("/api/payments/{id}", id).with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.message").value("Insufficient balance"));
    }

    @Test
    void returnsStructuredValidationErrorsIncludingMultipleErrorsForOneField() throws Exception {
        String invalidRequest = """
                {"orderId":"","channel":null,"amount":0.001,"account":"",
                 "currency":"usd","paymentMethod":""}
                """;

        mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidRequest))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("Request validation failed"))
                .andExpect(jsonPath("$.path").value("/api/payments"))
                .andExpect(jsonPath("$.validationErrors.orderId").exists())
                .andExpect(jsonPath("$.validationErrors.channel").exists())
                .andExpect(jsonPath("$.validationErrors.amount").exists())
                .andExpect(jsonPath("$.validationErrors.account").exists())
                .andExpect(jsonPath("$.validationErrors.currency").exists())
                .andExpect(jsonPath("$.validationErrors.paymentMethod").exists());
    }

    @Test
    void rejectsAmountsWithTooManyIntegerDigits() throws Exception {
        String invalidRequest = """
                {"orderId":"INV-12345","channel":"MOBILE_BANKING","amount":1000000000000000000,
                 "account":"1234567890","currency":"IDR","paymentMethod":"VA"}
                """;

        mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidRequest))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors.amount").exists());
    }

    @Test
    void rejectsMalformedJsonAndUnknownEnumValues() throws Exception {
        mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channel\":\"UNKNOWN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("Request body is malformed or contains an invalid value"));
    }

    @Test
    void rejectsMalformedUuidPathParameter() throws Exception {
        mockMvc.perform(get("/api/payments/not-a-uuid").with(jwt()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for path parameter: id"));
    }

    @Test
    void returnsConflictForDuplicateOrder() throws Exception {
        when(paymentService.create(any())).thenThrow(new DuplicateOrderException("INV-12345"));

        mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(
                        "A payment transaction already exists for orderId: INV-12345"));
    }

    @Test
    void returnsConflictForDatabaseConstraintViolation() throws Exception {
        when(paymentService.create(any())).thenThrow(new DataIntegrityViolationException("constraint"));

        mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message")
                        .value("A payment transaction conflicts with existing data"));
    }

    @Test
    void returnsNotFoundWhenPaymentIsMissing() throws Exception {
        UUID id = UUID.randomUUID();
        when(paymentService.getById(id)).thenThrow(new PaymentNotFoundException(id));

        mockMvc.perform(get("/api/payments/{id}", id).with(jwt()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Payment transaction not found: " + id));
    }

    @Test
    void hidesUnexpectedExceptionDetails() throws Exception {
        when(paymentService.create(any())).thenThrow(new IllegalStateException("sensitive internals"));

        mockMvc.perform(post("/api/payments")
                        .with(jwt())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest()))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value("An unexpected error occurred"));
    }

    private String validRequest() {
        return """
                {"orderId":"INV-12345","channel":"MOBILE_BANKING","amount":250000,
                 "account":"1234567890","currency":"IDR","paymentMethod":"VIRTUAL_ACCOUNT"}
                """;
    }

    private PaymentTransaction transaction() {
        return new PaymentTransaction("INV-12345", PaymentChannel.MOBILE_BANKING,
                new BigDecimal("250000.00"), "1234567890", "IDR", "VIRTUAL_ACCOUNT");
    }
}
