package com.circleup.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;

@SpringBootApplication
@EnableWebFluxSecurity
public class GatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    @Bean
    RouteLocator routes(RouteLocatorBuilder builder,
            @Value("${circleup.upstream.identity}") String identity,
            @Value("${circleup.upstream.group}") String groups,
            @Value("${circleup.upstream.policy}") String policy,
            @Value("${circleup.upstream.location}") String location) {
        return builder.routes()
                // Order matters: location endpoints are nested beneath the group URL.
                .route("location", r -> r.order(-100).path(
                    "/api/v1/groups/{groupId}/location-sessions", "/api/v1/groups/{groupId}/location-sessions/**",
                    "/api/v1/groups/{groupId}/location-pins", "/api/v1/groups/{groupId}/location-pins/**",
                    "/api/v1/groups/{groupId}/locations", "/api/v1/groups/{groupId}/locations/**",
                    "/api/v1/location-sessions/**", "/api/v1/location-pins/**").uri(location))
                .route("groups", r -> r.path("/api/v1/groups", "/api/v1/groups/**",
                    "/api/v1/invitations/**").uri(groups))
                .route("identity", r -> r.path("/api/v1/auth/**", "/api/v1/users/**",
                    "/api/v1/admin/users", "/api/v1/admin/users/**").uri(identity))
                .route("policy", r -> r.path("/api/v1/admin/policies", "/api/v1/admin/policies/**").uri(policy))
                .build();
    }

    @Bean
    SecurityWebFilterChain security(ServerHttpSecurity http) {
        var authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        var authentication = new JwtAuthenticationConverter();
        authentication.setJwtGrantedAuthoritiesConverter(authorities);
        return http
                // This API accepts Authorization headers, not browser login cookies.
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .authorizeExchange(auth -> auth
                    .pathMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                    .pathMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                        "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                    .pathMatchers("/api/v1/admin/**").hasRole("ADMIN")
                    .pathMatchers("/api/v1/**").authenticated()
                    .anyExchange().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(jwt ->
                    jwt.jwtAuthenticationConverter(new ReactiveJwtAuthenticationConverterAdapter(authentication))))
                .build();
    }
}
