package com.circleup.admin_service.exception;

import java.util.UUID;

public class ReportNotFoundException extends RuntimeException {

    public ReportNotFoundException(UUID reportId) {
        super("Report not found for id=" + reportId);
    }
}
