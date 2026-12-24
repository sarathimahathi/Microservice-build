package com.circleup.admin_service.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only endpoints used solely to exercise {@link SecurityConfig},
 * method-level {@code @PreAuthorize}, {@link ActorIdentityResolver}, and
 * {@link com.circleup.admin_service.exception.GlobalExceptionHandler} without
 * introducing Phase 4 controllers into production code.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestSecurityProbeController {

    @RestController
    static class ProbeController {

        private final ActorIdentityResolver actorIdentityResolver;

        ProbeController(ActorIdentityResolver actorIdentityResolver) {
            this.actorIdentityResolver = actorIdentityResolver;
        }

        @GetMapping("/api/v1/reports/probe")
        Map<String, Object> authenticatedProbe() {
            ActorContext actor = actorIdentityResolver.requireAuthenticatedActor();
            return Map.of("userId", actor.userId(), "authorities", actor.authorities());
        }

        @PostMapping("/api/v1/reports/probe-validation")
        Map<String, String> validationProbe(@Valid @RequestBody ProbePayload payload) {
            return Map.of("value", payload.value());
        }

        @GetMapping("/api/v1/reports/probe-error")
        Map<String, String> errorProbe() {
            throw new IllegalStateException("internal-secret-db-password-never-leak");
        }

        @GetMapping("/api/v1/admin/probe")
        @PreAuthorize(AdminRoles.HAS_ADMIN_OR_MODERATOR)
        Map<String, Object> adminOrModeratorProbe() {
            ActorContext actor = actorIdentityResolver.requireAuthenticatedActor();
            return Map.of("userId", actor.userId(), "authorities", actor.authorities());
        }

        @GetMapping("/api/v1/admin/audit-logs/probe")
        @PreAuthorize(AdminRoles.HAS_ADMIN)
        Map<String, Object> adminOnlyProbe() {
            ActorContext actor = actorIdentityResolver.requireAuthenticatedActor();
            return Map.of("userId", actor.userId(), "authorities", actor.authorities());
        }
    }

    record ProbePayload(@NotBlank(message = "value must not be blank") String value) {
    }
}
