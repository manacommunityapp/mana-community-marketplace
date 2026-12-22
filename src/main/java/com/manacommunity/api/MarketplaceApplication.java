package com.manacommunity.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@SpringBootApplication(scanBasePackages = {
        "com.manacommunity.api",
        "com.manacommunity.common.security",
        "com.manacommunity.common.outbox",
        "com.manacommunity.common.notification"
})
@EntityScan(basePackages = {
        "com.manacommunity.api",
        "com.manacommunity.common.model",
        "com.manacommunity.common.user.model",
        "com.manacommunity.common.outbox"
})
@EnableJpaRepositories(basePackages = {
        "com.manacommunity.api",
        "com.manacommunity.common.repository",
        "com.manacommunity.common.user.repository",
        "com.manacommunity.common.outbox"
})
@org.springframework.scheduling.annotation.EnableScheduling
public class MarketplaceApplication {

    public static void main(String[] args) {
        SpringApplication.run(MarketplaceApplication.class, args);
    }
}
