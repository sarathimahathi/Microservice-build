package com.circleup.gateway;

import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RemovePrivateHeaders {
    @Bean
    GlobalFilter stripClientIdentityHeaders() {
        return (exchange, chain) -> {
            var request = exchange.getRequest().mutate().headers(headers -> {
                headers.remove("X-Internal-Key");
                headers.remove("X-User-Id");
                headers.remove("X-User-Roles");
            }).build();
            return chain.filter(exchange.mutate().request(request).build());
        };
    }
}
