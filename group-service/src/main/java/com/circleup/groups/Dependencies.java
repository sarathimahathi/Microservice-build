package com.circleup.groups;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

@Component
class Dependencies {
    private static final Logger log = LoggerFactory.getLogger(Dependencies.class);
    private final String key;
    private final String identityUrl;
    private final String policyUrl;
    private final RestClient rest;

    Dependencies(@Value("${group.internal-api-key}") String key,
                 @Value("${group.identity-url}") String identityUrl,
                 @Value("${group.policy-url}") String policyUrl,
                 @Value("${group.dependency-timeout}") Duration timeout) {
        if (key.length() < 32) throw new IllegalStateException("INTERNAL_API_KEY must have at least 32 characters");
        this.key = key;
        this.identityUrl = identityUrl;
        this.policyUrl = policyUrl;
        if (timeout.isZero() || timeout.isNegative()) throw new IllegalStateException("Group dependency timeout must be positive");
        var http = HttpClient.newBuilder().connectTimeout(timeout).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(timeout);
        this.rest = RestClient.builder().requestFactory(factory).build();
    }

    void requireServiceKey(String provided) {
        if (provided == null || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),
                                                     provided.getBytes(StandardCharsets.UTF_8))) {
            throw GroupProblem.unauthorized();
        }
    }

    record Identity(UUID id, String email, String phone, LocalDate dateOfBirth, String status, UUID securityEpoch) {}

    Identity activeUser(UUID id) {
        var user = read(URI.create(identityUrl + "/internal/users/" + id), Identity.class, "identity");
        if (user == null || !id.equals(user.id()) || !"ACTIVE".equals(user.status())) {
            throw GroupProblem.forbidden("inactive_account", "An active account is required.");
        }
        return user;
    }

    Identity findRecipient(String channel, String destination) {
        var lookup = UriComponentsBuilder.fromUriString(identityUrl)
            .path("/internal/users/lookup")
            .queryParam(channel.toLowerCase(Locale.ROOT), "{destination}").encode()
            .buildAndExpand(destination).toUri();
        var user = read(lookup, Identity.class, "identity");
        if (user == null || user.id() == null || !"ACTIVE".equals(user.status())) {
            throw GroupProblem.badRequest("recipient_unavailable", "That contact is not available for an in-app invitation.");
        }
        return user;
    }

    record Policy(Integer minGroupSize, Integer maxGroupSize, Integer minJoinAge, Integer maxJoinAge) {}

    Policy policy(String region, String organization) {
        var url = UriComponentsBuilder.fromUriString(policyUrl).path("/internal/policies/effective");
        if (region != null) url.queryParam("region", region);
        if (organization != null) url.queryParam("organization", organization);
        var policy = read(url.build().encode().toUri(), Policy.class, "policy");
        if (policy == null || policy.minGroupSize() == null || policy.minGroupSize() < 1 ||
                policy.maxGroupSize() == null || policy.maxGroupSize() < policy.minGroupSize() ||
                policy.minJoinAge() == null || policy.minJoinAge() < 0 ||
                policy.maxJoinAge() == null || policy.maxJoinAge() < policy.minJoinAge()) {
            throw GroupProblem.dependency("policy_unavailable", "No usable group policy is available.");
        }
        return policy;
    }

    private <T> T read(URI url, Class<T> type, String dependency) {
        try {
            return rest.get().uri(url).header("X-Internal-Key", key).retrieve().body(type);
        } catch (RestClientResponseException failure) {
            if (failure.getStatusCode().equals(HttpStatus.NOT_FOUND)) return null;
            log.debug("{} dependency returned HTTP {}", dependency, failure.getStatusCode().value());
            throw unavailable(dependency);
        } catch (RestClientException failure) {
            log.debug("{} dependency read failed ({}/{})", dependency, failure.getClass().getSimpleName(),
                failure.getCause() == null ? "unknown" : failure.getCause().getClass().getSimpleName());
            throw unavailable(dependency);
        }
    }

    private GroupProblem unavailable(String dependency) {
        return GroupProblem.dependency(dependency + "_unavailable", "A required service is temporarily unavailable.");
    }
}
