package com.circleup.expense_service.client;

import com.circleup.expense_service.exception.ExternalServiceUnavailableException;
import com.circleup.expense_service.exception.GroupPreconditionRequiredException;
import com.circleup.expense_service.security.BearerTokenSupplier;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * HTTP adapter for Group Service {@code GET /api/groups/{uuid}}.
 * Forwards the caller's verified Bearer JWT, verifies active membership for the caller
 * and every expense participant, enforces {@code rules.expenses == true}, and handles
 * {@code 403}, {@code 404}, {@code 428}, and timeouts fail-closed.
 */
@Component
@ConditionalOnProperty(
        name = "circleup.group-service.enabled",
        havingValue = "true"
)
public class RestGroupMembershipClient implements GroupMembershipClient {

    private static final Logger log = LoggerFactory.getLogger(RestGroupMembershipClient.class);
    private static final String DEFAULT_GROUP_PATH = "/api/groups/{groupId}";

    private final RestClient restClient;
    private final String groupPath;
    private final BearerTokenSupplier bearerTokenSupplier;
    private final ObjectMapper objectMapper;

    @Autowired
    public RestGroupMembershipClient(
            @Value("${circleup.group-service.base-url:}") String baseUrl,
            @Value("${circleup.group-service.membership-path:" + DEFAULT_GROUP_PATH + "}") String membershipPath,
            @Value("${circleup.group-service.connect-timeout-ms:2000}") int connectTimeoutMs,
            @Value("${circleup.group-service.read-timeout-ms:3000}") int readTimeoutMs,
            BearerTokenSupplier bearerTokenSupplier,
            ObjectMapper objectMapper) {

        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("circleup.group-service.base-url must be configured when Group Service integration is enabled");
        }

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Math.max(100, connectTimeoutMs));
        requestFactory.setReadTimeout(Math.max(100, readTimeoutMs));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl.trim())
                .requestFactory(requestFactory)
                .build();
        this.groupPath = (membershipPath == null || membershipPath.isBlank())
                ? DEFAULT_GROUP_PATH
                : membershipPath.trim();
        this.bearerTokenSupplier = Objects.requireNonNull(
                bearerTokenSupplier, "bearerTokenSupplier must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    RestGroupMembershipClient(
            RestClient restClient,
            String groupPath,
            BearerTokenSupplier bearerTokenSupplier,
            ObjectMapper objectMapper) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.groupPath = (groupPath == null || groupPath.isBlank()) ? DEFAULT_GROUP_PATH : groupPath.trim();
        this.bearerTokenSupplier = Objects.requireNonNull(
                bearerTokenSupplier, "bearerTokenSupplier must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public void validateGroupAccess(String groupId, String actorUserId) {
        validateGroupMembers(groupId, actorUserId, Set.of());
    }

    @Override
    public void validateGroupMembers(
            String groupId,
            String actorUserId,
            Set<String> memberUserIds) {

        UUID groupUuid = parseGroupUuid(groupId);
        if (actorUserId == null || actorUserId.isBlank()) {
            throw new IllegalArgumentException("Actor user ID is required");
        }
        String normalizedActorId = actorUserId.trim();

        Set<String> requiredMembers = new HashSet<>();
        requiredMembers.add(normalizedActorId);
        if (memberUserIds != null) {
            for (String memberUserId : memberUserIds) {
                if (memberUserId == null || memberUserId.isBlank()) {
                    throw new IllegalArgumentException("Member user ID must not be blank");
                }
                requiredMembers.add(memberUserId.trim());
            }
        }

        String bearerToken = bearerTokenSupplier.getVerifiedBearerToken(normalizedActorId);

        String rawBody;
        try {
            rawBody = restClient.get()
                    .uri(groupPath, groupUuid)
                    .headers(headers -> headers.setBearerAuth(bearerToken))
                    .retrieve()
                    .body(String.class);
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            if (code == HttpStatus.NOT_FOUND.value()) {
                throw new NoSuchElementException("Group not found");
            }
            if (code == HttpStatus.FORBIDDEN.value()) {
                throw new AccessDeniedException("User is not an authorized member of this group");
            }
            if (code == HttpStatus.PRECONDITION_REQUIRED.value()) {
                throw new GroupPreconditionRequiredException(
                        "Group Service requires profile registration before accessing group resources"
                );
            }
            if (code == HttpStatus.BAD_REQUEST.value()) {
                throw new IllegalArgumentException("Invalid group or membership reference");
            }
            if (code == HttpStatus.UNAUTHORIZED.value()) {
                log.warn("Upstream Group Service rejected forwarded bearer credentials with HTTP 401");
                throw new ExternalServiceUnavailableException(
                        "Group validation service rejected authentication"
                );
            }
            log.warn("Upstream Group Service returned HTTP {} during group validation", code);
            throw new ExternalServiceUnavailableException("Group validation service is unavailable");
        } catch (ResourceAccessException ex) {
            log.warn("Group validation service request failed or timed out ({})", ex.getClass().getSimpleName());
            throw new ExternalServiceUnavailableException("Group validation service is unreachable", ex);
        } catch (RestClientException ex) {
            log.warn("Group validation service client failure ({})", ex.getClass().getSimpleName());
            throw new ExternalServiceUnavailableException("Group validation service returned an invalid response", ex);
        }

        validateGroupResponse(rawBody, groupUuid, normalizedActorId, requiredMembers);
    }

    private void validateGroupResponse(
            String rawBody,
            UUID expectedGroupId,
            String normalizedActorId,
            Set<String> requiredMembers) {

        if (rawBody == null || rawBody.isBlank()) {
            throw new ExternalServiceUnavailableException("Group validation service returned an empty response");
        }

        GroupResponse group;
        try {
            group = objectMapper.readValue(rawBody, GroupResponse.class);
        } catch (JacksonException ex) {
            log.warn("Failed parsing Group Service response JSON ({})", ex.getClass().getSimpleName());
            throw new ExternalServiceUnavailableException("Group validation service returned malformed JSON");
        }

        if (group == null || group.members() == null || group.rules() == null || group.rules().expenses() == null) {
            throw new ExternalServiceUnavailableException("Group validation service returned an incomplete group payload");
        }

        if (group.id() != null && !expectedGroupId.equals(group.id())) {
            throw new ExternalServiceUnavailableException("Group validation service returned a mismatched group identifier");
        }

        Set<String> activeMemberIds = new HashSet<>();
        for (GroupMember member : group.members()) {
            if (member == null || member.uid() == null || member.uid().isBlank()) {
                throw new ExternalServiceUnavailableException("Group validation service returned malformed member records");
            }
            activeMemberIds.add(member.uid().trim());
        }

        if (!activeMemberIds.contains(normalizedActorId)) {
            throw new AccessDeniedException("User is not an authorized member of this group");
        }

        if (!Boolean.TRUE.equals(group.rules().expenses())) {
            throw new AccessDeniedException("Expenses are disabled for this group");
        }

        for (String requiredMember : requiredMembers) {
            if (!activeMemberIds.contains(requiredMember)) {
                throw new AccessDeniedException("All expense participants must be active members of this group");
            }
        }
    }

    private UUID parseGroupUuid(String groupId) {
        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Group ID is required");
        }
        String trimmed = groupId.trim();
        try {
            UUID parsed = UUID.fromString(trimmed);
            if (!parsed.toString().equalsIgnoreCase(trimmed)) {
                throw new IllegalArgumentException("Group ID must be a canonical UUID");
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Group ID must be a valid UUID");
        }
    }

    record GroupResponse(
            UUID id,
            String name,
            String owner,
            UUID invite,
            List<GroupMember> members,
            GroupRules rules
    ) {
    }

    record GroupMember(
            String uid,
            String name,
            UUID membership
    ) {
    }

    record GroupRules(
            Integer capacity,
            Boolean expenses,
            Boolean events,
            Boolean pins,
            Integer minimum,
            Integer registerMin,
            Integer registerMax,
            Integer joinMin,
            Integer joinMax,
            Boolean photos,
            Boolean calls,
            Integer imageMb,
            Integer storageMb,
            Integer participants,
            Integer minutes
    ) {
    }
}
