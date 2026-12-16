package com.circleup.groups;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class GroupSecurity {
    @Bean
    SecurityFilterChain groupSecurityChain(HttpSecurity http) throws Exception {
        return http
            // Only bearer tokens (no cookies/session or HTTP Basic) authenticate public API calls.
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(requests -> requests
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers("/actuator/health").permitAll()
                // Every internal controller method requires the service key, never a user claim.
                .requestMatchers("/internal/groups/**").permitAll()
                .requestMatchers("/api/v1/groups", "/api/v1/groups/**", "/api/v1/invitations/**").authenticated()
                .anyRequest().denyAll())
            .oauth2ResourceServer(resource -> resource.jwt(Customizer.withDefaults()))
            .build();
    }
}
