package com.circleup.admin_service.service;

import com.circleup.admin_service.entity.ModerationActionType;
import com.circleup.admin_service.entity.ReportStatus;
import com.circleup.admin_service.exception.InvalidReportStateTransitionException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Centralized validation of the report moderation lifecycle:
 * {@code PENDING -> UNDER_REVIEW | APPROVED | DISMISSED} and
 * {@code UNDER_REVIEW -> APPROVED | DISMISSED | PENDING}.
 * {@code APPROVED} and {@code DISMISSED} are terminal.
 */
@Component
public class ReportStateMachine {

    private static final Map<ReportStatus, Set<ReportStatus>> ALLOWED_TRANSITIONS = buildTransitions();

    private static Map<ReportStatus, Set<ReportStatus>> buildTransitions() {
        Map<ReportStatus, Set<ReportStatus>> map = new EnumMap<>(ReportStatus.class);
        map.put(ReportStatus.PENDING, EnumSet.of(
                ReportStatus.UNDER_REVIEW,
                ReportStatus.APPROVED,
                ReportStatus.DISMISSED
        ));
        map.put(ReportStatus.UNDER_REVIEW, EnumSet.of(
                ReportStatus.APPROVED,
                ReportStatus.DISMISSED,
                ReportStatus.PENDING
        ));
        map.put(ReportStatus.APPROVED, EnumSet.noneOf(ReportStatus.class));
        map.put(ReportStatus.DISMISSED, EnumSet.noneOf(ReportStatus.class));
        return map;
    }

    public void validateTransition(ReportStatus from, ReportStatus to) {
        if (from == null || to == null) {
            throw new InvalidReportStateTransitionException("Report status transition requires non-null states.");
        }
        if (from == to) {
            throw new InvalidReportStateTransitionException(
                    "Report is already in status " + from + "."
            );
        }
        Set<ReportStatus> allowed = ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
        if (!allowed.contains(to)) {
            throw new InvalidReportStateTransitionException(from, to);
        }
    }

    public ModerationActionType actionTypeForTransition(ReportStatus to) {
        return switch (to) {
            case UNDER_REVIEW -> ModerationActionType.START_REVIEW;
            case PENDING -> ModerationActionType.RELEASE_TO_QUEUE;
            case APPROVED -> ModerationActionType.APPROVE_REPORT;
            case DISMISSED -> ModerationActionType.DISMISS_REPORT;
        };
    }

    public boolean requiresReason(ReportStatus targetStatus) {
        return targetStatus == ReportStatus.PENDING
                || targetStatus == ReportStatus.APPROVED
                || targetStatus == ReportStatus.DISMISSED;
    }
}
