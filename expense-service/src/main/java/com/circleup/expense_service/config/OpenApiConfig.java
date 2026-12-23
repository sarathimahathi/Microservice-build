package com.circleup.expense_service.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI expenseServiceOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("CircleUp Expense Service API")
                        .version("v1")
                        .description("""
                                Shared group expense, adjustment, settlement, balance calculation,
                                and debt simplification APIs for CircleUp.

                                Key conventions:
                                - All monetary values (`*Minor`) are integer amounts in minor currency units (e.g., paise/cents).
                                - `POST /api/v1/groups/{groupId}/expenses` and `POST /api/v1/groups/{groupId}/settlements` require an `Idempotency-Key` header (max 128 characters).
                                - Optional `X-Correlation-Id` (or `X-Request-Id`) headers are validated and echoed in `X-Correlation-Id` on every response (auto-generated UUID when omitted).
                                """));
    }

    @Bean
    public OperationCustomizer correlationIdHeaderCustomizer() {
        return (operation, handlerMethod) -> {
            Parameter correlationIdHeader = new Parameter()
                    .in("header")
                    .name("X-Correlation-Id")
                    .required(false)
                    .description("Optional request correlation ID (alphanumeric and . _ : - up to 100 chars). Echoed on response or auto-generated.")
                    .schema(new StringSchema().maxLength(100));

            operation.addParametersItem(correlationIdHeader);
            return operation;
        };
    }
}
