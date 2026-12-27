package com.circleup.admin_service.grpc;

import java.util.Optional;
import java.util.UUID;

/**
 * Documented pending integration port for the teammate-owned Event Service.
 * CircleUp's Event Service is developed independently by teammates; Admin Service does not
 * fabricate Event Service endpoints, schemas, or database state ahead of contract delivery.
 */
public interface ExternalEventModerationPort {

    /**
     * Requests read-only event metadata from the external Event Service when an adapter is available.
     */
    Optional<EventModerationSummary> fetchEventModerationSummary(UUID eventId);

    /**
     * Requests moderation action execution on the external Event Service using an idempotent
     * operation identifier when an adapter is available.
     */
    EventEnforcementContractResult requestEventModeration(UUID operationId, UUID reportId, UUID eventId, String reason);

    record EventModerationSummary(UUID eventId, String title, String status) {
    }

    record EventEnforcementContractResult(boolean contractAvailable, boolean enforced, String statusMessage) {
    }
}
