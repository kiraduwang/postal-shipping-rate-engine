package com.shiprule;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ShipRuleApplication {

    public static void main(String[] args) {
        SpringApplication.run(ShipRuleApplication.class, args);
    }
}
