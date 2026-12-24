package com.circleup.admin_service.exception;

import com.circleup.admin_service.entity.ReportStatus;

public class InvalidReportStateTransitionException extends RuntimeException {

    public InvalidReportStateTransitionException(ReportStatus from, ReportStatus to) {
        super("Transition from " + from + " to " + to + " is not permitted.");
    }

    public InvalidReportStateTransitionException(String message) {
        super(message);
    }
}
