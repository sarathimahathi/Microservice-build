package com.circleup.expense_service.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(
        name = "circleup.idempotency.cleanup.enabled",
        havingValue = "true"
)
public class CleanupSchedulingConfig {
}
