package com.circleup.media_service.service;

/**
 * Service boundary invoked by {@link AdminEnforcementKafkaListener} to enforce validated
 * {@code ADMIN_ENFORCEMENT_REQUESTED} takedown commands within transactional PostgreSQL state.
 */
public interface ModerationEnforcementProcessor {

    /**
     * Executes idempotent moderation enforcement for the validated event. Implementations must commit
     * database state before returning cleanly; throwing an exception aborts acknowledgement.
     */
    void process(AdminEnforcementEvent event);
}
