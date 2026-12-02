package com.kenisha.payment_gateway.integration.biller.client;

import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentRequest;
import com.kenisha.payment_gateway.integration.biller.dto.BillerPaymentResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "biller")
public interface BillerClient {

    @PostMapping("/api/biller/pay")
    BillerPaymentResponse pay(@RequestBody BillerPaymentRequest request,
                              @RequestHeader("Idempotency-Key") String idempotencyKey);
}
