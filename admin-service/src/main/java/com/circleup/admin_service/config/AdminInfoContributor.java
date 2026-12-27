package com.circleup.admin_service.config;

import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

/**
 * Contributes explicit, non-sensitive application metadata to {@code /actuator/info}
 * while keeping {@code management.info.env.enabled=false}.
 */
@Component
public class AdminInfoContributor implements InfoContributor {

    private final String appName;
    private final String appDescription;
    private final String appVersion;

    public AdminInfoContributor(
            @Value("${spring.application.name}") String appName,
            @Value("${info.app.description:CircleUp Admin and Moderation Service}") String appDescription,
            @Value("${info.app.version:0.0.1-SNAPSHOT}") String appVersion
    ) {
        this.appName = appName;
        this.appDescription = appDescription;
        this.appVersion = appVersion;
    }

    @Override
    public void contribute(Info.Builder builder) {
        builder.withDetail("app", Map.of(
                "name", appName,
                "description", appDescription,
                "version", appVersion
        ));
    }
}
