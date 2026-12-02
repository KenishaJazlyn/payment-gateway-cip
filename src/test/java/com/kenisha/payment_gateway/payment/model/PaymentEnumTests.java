package com.kenisha.payment_gateway.payment.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class PaymentEnumTests {

    @Test
    void exposesAllSupportedChannelsAndStatuses() {
        assertArrayEquals(new PaymentChannel[]{PaymentChannel.MOBILE_BANKING,
                PaymentChannel.INTERNET_BANKING, PaymentChannel.ATM}, PaymentChannel.values());
        assertArrayEquals(new PaymentStatus[]{PaymentStatus.PENDING,
                PaymentStatus.REVERSAL_PENDING, PaymentStatus.SUCCESS, PaymentStatus.FAILED}, PaymentStatus.values());
    }
}
