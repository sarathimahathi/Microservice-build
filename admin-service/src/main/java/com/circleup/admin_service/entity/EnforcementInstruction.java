package com.circleup.admin_service.entity;

/**
 * Follow-up enforcement instruction recorded alongside a moderation decision.
 */
public enum EnforcementInstruction {
    NONE,
    CONTENT_REMOVAL_REQUESTED,
    USER_WARNED,
    USER_SUSPENSION_REQUESTED,
    GROUP_RESTRICTED
}
