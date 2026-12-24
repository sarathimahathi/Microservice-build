package com.circleup.admin_service.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 3 specification metadata and JWT Bearer security scheme definition.
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI adminServiceOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("CircleUp Admin & Moderation Service API")
                        .description(
                                "REST APIs for submitting moderation reports, triaging the moderation queue, "
                                        + "managing report lifecycle transitions, recording moderation decisions, "
                                        + "and querying immutable administrative audit logs."
                        )
                        .version("v1"))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH_SCHEME))
                .components(new Components()
                        .addSecuritySchemes(
                                BEARER_AUTH_SCHEME,
                                new SecurityScheme()
                                        .name(BEARER_AUTH_SCHEME)
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")
                                        .description("JWT Bearer access token issued by the CircleUp Identity Service.")
                        ));
    }
}
