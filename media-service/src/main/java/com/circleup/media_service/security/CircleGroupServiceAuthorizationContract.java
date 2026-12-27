package com.circleup.media_service.security;

import com.circleup.media_service.exception.GroupPreconditionRequiredException;
import com.circleup.media_service.security.GroupAuthorizationContract.GroupMediaLimits;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Concrete {@link GroupAuthorizationContract} backed by Group Service {@code GET /api/groups/{id}}.
 * Forwards the caller's verified Bearer JWT from {@link BearerTokenSupplier} and enforces membership,
 * {@code rules.photos == true}, and policy minimum participant requirements without duplicating
 * Group Service state.
 *
 * <p>Activated only when both {@code media.security.group-service.enabled=true} and
 * {@code media.security.group-service.contract-verified=true} are explicitly set.
 */
@Component
@ConditionalOnProperty(
        name = {
            "media.security.group-service.enabled",
            "media.security.group-service.contract-verified"
        },
        havingValue = "true"
)
public class CircleGroupServiceAuthorizationContract implements GroupAuthorizationContract {

    private static final Logger log = LoggerFactory.getLogger(CircleGroupServiceAuthorizationContract.class);

    private final BearerTokenSupplier bearerTokenSupplier;
    private final ObjectMapper objectMapper;

    public CircleGroupServiceAuthorizationContract(
            BearerTokenSupplier bearerTokenSupplier,
            ObjectMapper objectMapper
    ) {
        this.bearerTokenSupplier = Objects.requireNonNull(
                bearerTokenSupplier, "bearerTokenSupplier must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public AuthorizationDecision evaluate(
            RestClient restClient,
            String groupId,
            String actorUserId,
            GroupPermissionAction action
    ) {
        UUID groupUuid = parseGroupUuid(groupId);
        String bearerToken = bearerTokenSupplier.getVerifiedBearerToken(actorUserId);

        String rawBody;
        try {
            rawBody = restClient.get()
                    .uri("/api/groups/{id}", groupUuid)
                    .headers(headers -> headers.setBearerAuth(bearerToken))
                    .retrieve()
                    .body(String.class);
        } catch (HttpStatusCodeException ex) {
            return translateHttpStatus(ex);
        } catch (ResourceAccessException ex) {
            log.warn("Group Service authorization request failed or timed out ({})",
                    ex.getClass().getSimpleName());
            return AuthorizationDecision.unavailable("Group Service is unavailable or timed out");
        } catch (RestClientException ex) {
            log.warn("Group Service authorization client failure ({})",
                    ex.getClass().getSimpleName());
            return AuthorizationDecision.unavailable("Group Service authorization request failed");
        }

        return evaluateResponseBody(rawBody, groupUuid, actorUserId, action);
    }

    private AuthorizationDecision translateHttpStatus(HttpStatusCodeException ex) {
        int statusCode = ex.getStatusCode().value();
        if (statusCode == HttpStatus.FORBIDDEN.value()) {
            return AuthorizationDecision.deny("Actor is not authorized to access this group");
        }
        if (statusCode == HttpStatus.NOT_FOUND.value()) {
            return AuthorizationDecision.deny("Group was not found or is not accessible");
        }
        if (statusCode == 428) {
            throw new GroupPreconditionRequiredException(
                    "Group Service requires profile registration before accessing group resources"
            );
        }
        if (statusCode == HttpStatus.UNAUTHORIZED.value()) {
            log.warn("Upstream Group Service rejected forwarded bearer credentials with HTTP 401");
            return AuthorizationDecision.unavailable(
                    "Group Service rejected authentication while verifying group permission"
            );
        }
        log.warn("Upstream Group Service authorization check returned HTTP {}", statusCode);
        return AuthorizationDecision.unavailable(
                "Group Service returned unexpected HTTP status " + statusCode
        );
    }

    private AuthorizationDecision evaluateResponseBody(
            String rawBody,
            UUID expectedGroupId,
            String actorUserId,
            GroupPermissionAction action
    ) {
        if (rawBody == null || rawBody.isBlank()) {
            return AuthorizationDecision.unavailable("Group Service returned an empty response");
        }

        GroupResponse group;
        try {
            group = objectMapper.readValue(rawBody, GroupResponse.class);
        } catch (JacksonException ex) {
            log.warn("Failed parsing Group Service response JSON ({})", ex.getClass().getSimpleName());
            return AuthorizationDecision.unavailable("Group Service returned malformed authorization JSON");
        }

        if (group == null || group.members() == null || group.rules() == null || group.rules().photos() == null) {
            return AuthorizationDecision.unavailable("Group Service returned an incomplete group payload");
        }

        if (group.id() != null && !expectedGroupId.equals(group.id())) {
            return AuthorizationDecision.unavailable("Group Service returned a mismatched group identifier");
        }

        boolean memberValid = true;
        boolean actorIsMember = false;
        for (GroupMember member : group.members()) {
            if (member == null || member.uid() == null || member.uid().isBlank()) {
                memberValid = false;
                break;
            }
            if (actorUserId.equals(member.uid().trim())) {
                actorIsMember = true;
            }
        }
        if (!memberValid) {
            return AuthorizationDecision.unavailable("Group Service returned malformed member records");
        }

        if (!actorIsMember) {
            return AuthorizationDecision.deny("Actor is not an active member of this group");
        }

        if (!Boolean.TRUE.equals(group.rules().photos())) {
            return AuthorizationDecision.deny("Photo sharing is disabled for this group");
        }

        Integer minimum = group.rules().minimum();
        if (minimum != null && minimum > 0 && group.members().size() < minimum) {
            return AuthorizationDecision.deny(
                    "Group does not meet minimum membership policy for " + action.name().toLowerCase()
            );
        }

        Long maxImageBytes = null;
        if (group.rules().imageMb() != null) {
            if (group.rules().imageMb() <= 0) {
                if (action == GroupPermissionAction.UPLOAD) {
                    return AuthorizationDecision.deny("Image uploads are disabled by group image size limit");
                }
                maxImageBytes = 0L;
            } else {
                maxImageBytes = toBytesSafe(group.rules().imageMb());
            }
        }

        Long maxStorageBytes = null;
        if (group.rules().storageMb() != null) {
            if (group.rules().storageMb() <= 0) {
                maxStorageBytes = 0L;
            } else {
                maxStorageBytes = toBytesSafe(group.rules().storageMb());
            }
        }

        return AuthorizationDecision.allow(new GroupMediaLimits(maxImageBytes, maxStorageBytes));
    }

    private static long toBytesSafe(int megabytes) {
        try {
            return Math.multiplyExact(megabytes, 1024L * 1024L);
        } catch (ArithmeticException ex) {
            return Long.MAX_VALUE;
        }
    }

    private UUID parseGroupUuid(String groupId) {
        try {
            UUID parsed = UUID.fromString(groupId);
            if (!parsed.toString().equalsIgnoreCase(groupId)) {
                throw new IllegalArgumentException("groupId must be a canonical UUID");
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("groupId must be a valid UUID");
        }
    }

    /**
     * Exact DTO matching {@code origin/main:backend/group/src/main/java/dev/circle/Groups.java}.
     */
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
