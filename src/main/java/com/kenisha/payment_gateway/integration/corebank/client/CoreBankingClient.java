package com.kenisha.payment_gateway.integration.corebank.client;

import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitRequest;
import com.kenisha.payment_gateway.integration.corebank.dto.CoreBankDebitResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

@FeignClient(name = "core-banking")
public interface CoreBankingClient {

    @PostMapping("/api/corebank/debit")
    CoreBankDebitResponse debit(@RequestBody CoreBankDebitRequest request,
                                @RequestHeader("Idempotency-Key") String idempotencyKey);
}
