package com.circleup.expense_service.client;

import com.circleup.expense_service.exception.ExternalServiceUnavailableException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Configurable HTTP adapter for validating group existence and membership with Group Service.
 * Exact endpoint URL and payload contract remain external configuration until confirmed by Group Service.
 */
@Component
@ConditionalOnProperty(
        name = "circleup.group-service.enabled",
        havingValue = "true"
)
public class RestGroupMembershipClient implements GroupMembershipClient {

    private final RestClient restClient;
    private final String membershipPath;

    @Autowired
    public RestGroupMembershipClient(
            @Value("${circleup.group-service.base-url:}") String baseUrl,
            @Value("${circleup.group-service.membership-path:}") String membershipPath,
            @Value("${circleup.group-service.connect-timeout-ms:2000}") int connectTimeoutMs,
            @Value("${circleup.group-service.read-timeout-ms:3000}") int readTimeoutMs) {

        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("circleup.group-service.base-url must be configured when Group Service integration is enabled");
        }
        if (membershipPath == null || membershipPath.isBlank()) {
            throw new IllegalStateException("circleup.group-service.membership-path must be configured when Group Service integration is enabled");
        }

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Math.max(100, connectTimeoutMs));
        requestFactory.setReadTimeout(Math.max(100, readTimeoutMs));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl.trim())
                .requestFactory(requestFactory)
                .build();
        this.membershipPath = membershipPath.trim();
    }

    RestGroupMembershipClient(RestClient restClient, String membershipPath) {
        this.restClient = restClient;
        this.membershipPath = membershipPath;
    }

    @Override
    public void validateGroupAccess(String groupId, String actorUserId) {
        validateGroupMembers(groupId, actorUserId, Set.of(actorUserId));
    }

    @Override
    public void validateGroupMembers(
            String groupId,
            String actorUserId,
            Set<String> memberUserIds) {

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("groupId", groupId);
        body.put("actorUserId", actorUserId);
        body.put("memberUserIds", memberUserIds);

        try {
            GroupMembershipValidationResponse response = restClient.post()
                    .uri(membershipPath, groupId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(GroupMembershipValidationResponse.class);

            if (response == null) {
                throw new ExternalServiceUnavailableException("Group validation service returned an empty response");
            }
            if (!response.groupExists()) {
                throw new NoSuchElementException("Group not found");
            }
            if (!response.actorAuthorized() || !response.allMembersValid()) {
                throw new AccessDeniedException("User is not an authorized member of this group");
            }
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            if (code == HttpStatus.NOT_FOUND.value()) {
                throw new NoSuchElementException("Group not found");
            }
            if (code == HttpStatus.FORBIDDEN.value()) {
                throw new AccessDeniedException("User is not an authorized member of this group");
            }
            if (code == HttpStatus.BAD_REQUEST.value()) {
                throw new IllegalArgumentException("Invalid group or membership reference");
            }
            throw new ExternalServiceUnavailableException("Group validation service is unavailable", ex);
        } catch (ResourceAccessException ex) {
            throw new ExternalServiceUnavailableException("Group validation service is unreachable", ex);
        }
    }

    public record GroupMembershipValidationResponse(
            boolean groupExists,
            boolean actorAuthorized,
            boolean allMembersValid
    ) {
    }
}
