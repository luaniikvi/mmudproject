package com.payment.fraud;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(scanBasePackages = {"com.payment.fraud", "com.payment.common"})
public class FraudEngineApplication {
    public static void main(String[] args) {
        SpringApplication.run(FraudEngineApplication.class, args);
    }
}
