package com.circleup.media_service.config;

import com.circleup.media_service.security.GroupAuthorizationClient;
import com.circleup.media_service.security.GroupAuthorizationContract;
import com.circleup.media_service.security.RestClientGroupAuthorizationClient;
import com.circleup.media_service.security.UnconfiguredGroupAuthorizationClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Configures Group Service authorization infrastructure.
 * Preserves fail-closed {@link UnconfiguredGroupAuthorizationClient} by default and blocks enabling
 * {@link RestClientGroupAuthorizationClient} unless {@code media.security.group-service.enabled=true},
 * {@code media.security.group-service.contract-verified=true}, a valid {@code http/https}
 * {@code base-url}, and a {@link GroupAuthorizationContract} bean are all supplied.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GroupAuthorizationProperties.class)
public class GroupAuthorizationConfig {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(name = "media.security.group-service.enabled", havingValue = "true")
    static class EnabledGroupAuthorizationConfiguration {

        @Bean
        @ConditionalOnMissingBean(GroupAuthorizationClient.class)
        GroupAuthorizationClient restClientGroupAuthorizationClient(
                GroupAuthorizationProperties properties,
                ObjectProvider<RestClient.Builder> restClientBuilderProvider,
                ObjectProvider<GroupAuthorizationContract> contractProvider
        ) {
            validateActivationPrerequisites(properties, contractProvider.getIfAvailable());
            RestClient.Builder builder = restClientBuilderProvider.getIfAvailable(RestClient::builder);
            RestClient restClient = buildRestClient(builder, properties);
            return new RestClientGroupAuthorizationClient(restClient, contractProvider.getObject());
        }
    }

    @Bean
    @ConditionalOnProperty(
            name = "media.security.group-service.enabled",
            havingValue = "false",
            matchIfMissing = true
    )
    @ConditionalOnMissingBean(GroupAuthorizationClient.class)
    public GroupAuthorizationClient unconfiguredGroupAuthorizationClient() {
        return new UnconfiguredGroupAuthorizationClient();
    }

    @Bean
    SmartInitializingSingleton groupAuthorizationContractValidator(
            GroupAuthorizationProperties properties,
            GroupAuthorizationClient groupAuthorizationClient
    ) {
        return () -> {
            if (!properties.isEnabled()) {
                return;
            }
            if (!properties.isContractVerified()) {
                throw new IllegalStateException(
                        "media.security.group-service.contract-verified must be true when "
                                + "media.security.group-service.enabled=true"
                );
            }
            validateBaseUrl(properties.getBaseUrl());
            if (groupAuthorizationClient instanceof UnconfiguredGroupAuthorizationClient) {
                throw new IllegalStateException(
                        "media.security.group-service.enabled=true requires a contract-backed GroupAuthorizationClient"
                );
            }
        };
    }

    /**
     * Builds a bounded-timeout {@link RestClient} for Group Service authorization calls.
     */
    public static RestClient buildRestClient(RestClient.Builder builder, GroupAuthorizationProperties properties) {
        String normalizedBaseUrl = validateBaseUrl(properties.getBaseUrl());
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getReadTimeoutMs()));
        return builder.clone()
                .baseUrl(normalizedBaseUrl)
                .requestFactory(requestFactory)
                .build();
    }

    private static void validateActivationPrerequisites(
            GroupAuthorizationProperties properties,
            GroupAuthorizationContract contract
    ) {
        if (!properties.isContractVerified()) {
            throw new IllegalStateException(
                    "media.security.group-service.enabled=true requires "
                            + "media.security.group-service.contract-verified=true"
            );
        }
        validateBaseUrl(properties.getBaseUrl());
        if (contract == null) {
            throw new IllegalStateException(
                    "media.security.group-service.enabled=true requires a confirmed GroupAuthorizationContract bean; "
                            + "Group Service API contract is not yet available in this repository"
            );
        }
    }

    private static String validateBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException(
                    "media.security.group-service.base-url must be explicitly configured when "
                            + "media.security.group-service.enabled=true"
            );
        }
        String trimmed = baseUrl.trim();
        URI parsed = URI.create(trimmed);
        String scheme = parsed.getScheme();
        if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))
                || parsed.getHost() == null || parsed.getHost().isBlank()) {
            throw new IllegalStateException(
                    "media.security.group-service.base-url must be a valid http or https URL"
            );
        }
        return trimmed;
    }
}
