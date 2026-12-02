package com.kenisha.payment_gateway.integration;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DownstreamCallExecutorTests {

    @Test
    void retriesTemporaryGatewayErrorAndReturnsSuccessfulResponse() {
        DownstreamCallExecutor executor = executor();
        FeignException unavailable = feignException(503);
        AtomicInteger attempts = new AtomicInteger();

        String result = executor.execute("biller", () -> {
            if (attempts.incrementAndGet() == 1) {
                throw unavailable;
            }
            return "ok";
        });

        assertEquals("ok", result);
        assertEquals(2, attempts.get());
    }

    @Test
    void doesNotRetryClientErrors() {
        DownstreamCallExecutor executor = executor();
        FeignException badRequest = feignException(400);
        AtomicInteger attempts = new AtomicInteger();

        assertThrows(FeignException.class, () -> executor.execute("biller", () -> {
            attempts.incrementAndGet();
            throw badRequest;
        }));

        assertEquals(1, attempts.get());
    }

    @Test
    void opensCircuitAfterRepeatedDownstreamFailuresAndRejectsCalls() {
        DownstreamCallExecutor executor = executor();
        FeignException unavailable = feignException(503);
        AtomicInteger attempts = new AtomicInteger();

        assertThrows(FeignException.class, () -> executor.execute("core-banking", () -> {
            attempts.incrementAndGet();
            throw unavailable;
        }));
        assertThrows(FeignException.class, () -> executor.execute("core-banking", () -> {
            attempts.incrementAndGet();
            throw unavailable;
        }));

        assertThrows(CallNotPermittedException.class, () -> executor.execute("core-banking", () -> {
            attempts.incrementAndGet();
            return "should not run";
        }));
        assertEquals(4, attempts.get(), "the two initial calls each allow one bounded retry");
    }

    @Test
    void retriesOnlyGatewayTimeoutAndUnavailableStatuses() {
        assertTrue(DownstreamCallExecutor.isRetryable(feignException(502)));
        assertTrue(DownstreamCallExecutor.isRetryable(feignException(503)));
        assertTrue(DownstreamCallExecutor.isRetryable(feignException(504)));
        assertTrue(DownstreamCallExecutor.isRetryable(feignException(-1)), "transport and timeout errors are retried");
        assertFalse(DownstreamCallExecutor.isRetryable(feignException(500)));
        assertFalse(DownstreamCallExecutor.isRetryable(feignException(400)));
        assertFalse(DownstreamCallExecutor.isRetryable(new IllegalStateException("bug")));
    }

    @Test
    void circuitBreakerCountsServerAndTransportErrorsButNotClientErrors() {
        assertTrue(DownstreamCallExecutor.isCircuitBreakerFailure(feignException(500)));
        assertTrue(DownstreamCallExecutor.isCircuitBreakerFailure(feignException(-1)));
        assertFalse(DownstreamCallExecutor.isCircuitBreakerFailure(feignException(400)));
        assertFalse(DownstreamCallExecutor.isCircuitBreakerFailure(new IllegalStateException("bug")));
    }

    private DownstreamCallExecutor executor() {
        CircuitBreakerConfig circuitBreakerConfig = CircuitBreakerConfig.custom()
                .slidingWindowSize(2)
                .minimumNumberOfCalls(2)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofHours(1))
                .recordException(DownstreamCallExecutor::isCircuitBreakerFailure)
                .build();
        RetryConfig retryConfig = RetryConfig.custom()
                .maxAttempts(2)
                .waitDuration(Duration.ofMillis(1))
                .retryOnException(DownstreamCallExecutor::isRetryable)
                .build();
        return new DownstreamCallExecutor(CircuitBreakerRegistry.of(circuitBreakerConfig),
                RetryRegistry.of(retryConfig));
    }

    private FeignException feignException(int status) {
        FeignException exception = mock(FeignException.class);
        when(exception.status()).thenReturn(status);
        return exception;
    }
}
