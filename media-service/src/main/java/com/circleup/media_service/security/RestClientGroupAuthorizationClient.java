package com.circleup.media_service.security;

import com.circleup.media_service.exception.AuthenticationRequiredException;
import com.circleup.media_service.exception.AuthorizationServiceException;
import com.circleup.media_service.exception.GroupAccessDeniedException;
import com.circleup.media_service.exception.GroupPreconditionRequiredException;
import com.circleup.media_service.security.GroupAuthorizationContract.Allowed;
import com.circleup.media_service.security.GroupAuthorizationContract.AuthorizationDecision;
import com.circleup.media_service.security.GroupAuthorizationContract.Denied;
import com.circleup.media_service.security.GroupAuthorizationContract.GroupMediaLimits;
import com.circleup.media_service.security.GroupAuthorizationContract.Unavailable;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Spring {@link RestClient}-backed {@link GroupAuthorizationClient} adapter infrastructure.
 * Enforces input validation, bounded HTTP timeouts, fail-closed {@code 403}/{@code 503} error
 * mapping, and never trusts client-supplied group memberships or roles.
 *
 * <p>Activated only when a confirmed {@link GroupAuthorizationContract} bean is supplied and both
 * {@code media.security.group-service.enabled=true} and
 * {@code media.security.group-service.contract-verified=true} are explicitly set.
 */
public class RestClientGroupAuthorizationClient implements GroupAuthorizationClient {

    private static final Logger log = LoggerFactory.getLogger(RestClientGroupAuthorizationClient.class);
    private static final int MAX_GROUP_ID_LENGTH = 100;

    private final RestClient restClient;
    private final GroupAuthorizationContract contract;
    private final ThreadLocal<Map<String, GroupMediaLimits>> resolvedLimits =
            ThreadLocal.withInitial(HashMap::new);

    public RestClientGroupAuthorizationClient(
            RestClient restClient,
            GroupAuthorizationContract contract
    ) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.contract = Objects.requireNonNull(contract, "contract must not be null");
    }

    @Override
    public GroupMediaLimits getResolvedMediaLimits(String groupId) {
        if (groupId == null || groupId.isBlank()) {
            return GroupMediaLimits.UNSPECIFIED;
        }
        GroupMediaLimits limits = resolvedLimits.get().get(groupId.trim());
        return limits != null ? limits : GroupMediaLimits.UNSPECIFIED;
    }

    @Override
    public void verifyUploadPermission(String groupId, String actorUserId) {
        verifyPermission(groupId, actorUserId, GroupPermissionAction.UPLOAD);
    }

    @Override
    public void verifyReadPermission(String groupId, String actorUserId) {
        verifyPermission(groupId, actorUserId, GroupPermissionAction.READ);
    }

    @Override
    public void verifyWritePermission(String groupId, String actorUserId) {
        verifyPermission(groupId, actorUserId, GroupPermissionAction.WRITE);
    }

    private void verifyPermission(String groupId, String actorUserId, GroupPermissionAction action) {
        String normalizedActorId = ActorIdentityValidator.validateAndNormalize(actorUserId);
        String normalizedGroupId = validateGroupId(groupId);
        resolvedLimits.get().remove(normalizedGroupId);

        AuthorizationDecision decision;
        try {
            decision = contract.evaluate(restClient, normalizedGroupId, normalizedActorId, action);
        } catch (AuthenticationRequiredException
                | GroupPreconditionRequiredException
                | GroupAccessDeniedException
                | AuthorizationServiceException
                | IllegalArgumentException ex) {
            throw ex;
        } catch (HttpStatusCodeException ex) {
            if (ex.getStatusCode().value() == HttpStatus.FORBIDDEN.value()) {
                throw new GroupAccessDeniedException("Actor is not authorized for group " + action.name().toLowerCase());
            }
            log.warn("Group authorization check failed with upstream HTTP status {} ({})",
                    ex.getStatusCode().value(), ex.getClass().getSimpleName());
            throw new AuthorizationServiceException("Group Service returned unexpected status during authorization", ex);
        } catch (ResourceAccessException ex) {
            log.warn("Group authorization request timed out or failed to connect ({})",
                    ex.getClass().getSimpleName());
            throw new AuthorizationServiceException("Group Service is unavailable or timed out", ex);
        } catch (RestClientException ex) {
            log.warn("Group authorization response could not be processed ({})",
                    ex.getClass().getSimpleName());
            throw new AuthorizationServiceException("Group Service returned an invalid response", ex);
        } catch (RuntimeException ex) {
            log.warn("Unexpected failure during group authorization check ({})",
                    ex.getClass().getSimpleName());
            throw new AuthorizationServiceException("Group Service authorization check failed", ex);
        }

        switch (decision) {
            case Allowed allowed -> {
                resolvedLimits.get().put(normalizedGroupId, allowed.limits());
            }
            case Denied denied -> {
                String reason = (denied.reason() != null && !denied.reason().isBlank())
                        ? denied.reason()
                        : "Actor is not authorized for group " + action.name().toLowerCase();
                throw new GroupAccessDeniedException(reason);
            }
            case Unavailable unavailable -> {
                String reason = (unavailable.reason() != null && !unavailable.reason().isBlank())
                        ? unavailable.reason()
                        : "Group Service authorization is unavailable";
                throw new AuthorizationServiceException(reason);
            }
            case null -> throw new AuthorizationServiceException(
                    "Group Service contract returned a null authorization decision");
        }
    }

    private String validateGroupId(String groupId) {
        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("groupId must not be blank");
        }
        String trimmed = groupId.trim();
        if (trimmed.length() > MAX_GROUP_ID_LENGTH) {
            throw new IllegalArgumentException("groupId exceeds maximum length of " + MAX_GROUP_ID_LENGTH);
        }
        return trimmed;
    }
}
