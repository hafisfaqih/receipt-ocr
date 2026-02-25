package com.example.receiptocr;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

@SpringBootApplication
@EnableJpaAuditing
public class ReceiptOcrApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReceiptOcrApplication.class, args);
    }
}
