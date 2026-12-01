package com.kenisha.payment_gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;

import static org.mockito.Mockito.mockStatic;

class PaymentGatewayApplicationTests {

	@Test
	void mainDelegatesToSpringApplication() {
		String[] args = {"--spring.main.web-application-type=none"};
		try (var springApplication = mockStatic(SpringApplication.class)) {
			PaymentGatewayApplication.main(args);

			springApplication.verify(() -> SpringApplication.run(PaymentGatewayApplication.class, args));
		}
	}

}
