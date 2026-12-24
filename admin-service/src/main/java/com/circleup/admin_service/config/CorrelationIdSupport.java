package com.circleup.admin_service.config;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.util.StringUtils;

/**
 * Validates, generates, and retrieves request correlation identifiers without
 * treating them as authentication or authorization material.
 */
public final class CorrelationIdSupport {

    public static final String HEADER_NAME = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";
    public static final String REQUEST_ATTRIBUTE = CorrelationIdSupport.class.getName() + ".CORRELATION_ID";
    public static final int MAX_LENGTH = 64;

    private static final Pattern SAFE_CORRELATION_ID = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private CorrelationIdSupport() {
    }

    public static String resolveOrGenerate(String incomingHeader) {
        if (StringUtils.hasText(incomingHeader)) {
            String trimmed = incomingHeader.trim();
            if (trimmed.length() <= MAX_LENGTH && SAFE_CORRELATION_ID.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString();
    }

    public static String currentCorrelationId(HttpServletRequest request) {
        if (request != null) {
            Object attr = request.getAttribute(REQUEST_ATTRIBUTE);
            if (attr instanceof String correlationId && StringUtils.hasText(correlationId)) {
                return correlationId;
            }
        }
        return MDC.get(MDC_KEY);
    }
}
