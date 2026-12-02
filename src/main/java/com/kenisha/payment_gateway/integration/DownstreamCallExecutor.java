package com.kenisha.payment_gateway.integration;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/** Applies bounded retry and circuit breaking to synchronous downstream calls. */
@Component
public class DownstreamCallExecutor {

    private final CircuitBreakerRegistry circuitBreakers;
    private final RetryRegistry retries;

    public DownstreamCallExecutor(CircuitBreakerRegistry circuitBreakers, RetryRegistry retries) {
        this.circuitBreakers = circuitBreakers;
        this.retries = retries;
    }

    public <T> T execute(String downstream, Supplier<T> call) {
        CircuitBreaker circuitBreaker = circuitBreakers.circuitBreaker(downstream);
        Retry retry = retries.retry(downstream);
        Supplier<T> retriedCall = Retry.decorateSupplier(retry, call);
        return CircuitBreaker.decorateSupplier(circuitBreaker, retriedCall).get();
    }

    public static boolean isRetryable(Throwable throwable) {
        if (!(throwable instanceof FeignException exception)) {
            return false;
        }
        int status = exception.status();
        return status < 0 || status == 502 || status == 503 || status == 504;
    }

    public static boolean isCircuitBreakerFailure(Throwable throwable) {
        if (!(throwable instanceof FeignException exception)) {
            return false;
        }
        int status = exception.status();
        return status < 0 || status >= 500;
    }
}
