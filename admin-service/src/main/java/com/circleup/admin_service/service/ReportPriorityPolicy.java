package com.circleup.admin_service.service;

import com.circleup.admin_service.entity.ReportCategory;
import com.circleup.admin_service.entity.ReportPriority;
import com.circleup.admin_service.entity.TargetType;
import org.springframework.stereotype.Component;

/**
 * Centralized deterministic priority policy applied on report submission.
 */
@Component
public class ReportPriorityPolicy {

    public ReportPriority determinePriority(ReportCategory category, TargetType targetType) {
        if (category == null) {
            return ReportPriority.NORMAL;
        }
        return switch (category) {
            case FRAUD -> (targetType == TargetType.EXPENSE || targetType == TargetType.USER)
                    ? ReportPriority.URGENT
                    : ReportPriority.HIGH;
            case HARASSMENT, IMPERSONATION -> ReportPriority.HIGH;
            case INAPPROPRIATE_CONTENT, MISUSE_OF_EXPENSE -> ReportPriority.NORMAL;
            case SPAM, OTHER -> ReportPriority.LOW;
        };
    }
}
