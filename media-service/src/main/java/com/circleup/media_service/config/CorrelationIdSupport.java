package com.circleup.media_service.config;

import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;

/**
 * Validates, normalizes, generates, and scopes request correlation identifiers across HTTP requests,
 * SLF4J {@link MDC}, and transactional {@code outbox_events}.
 */
public final class CorrelationIdSupport {

    public static final String HEADER_CORRELATION_ID = "X-Correlation-Id";
    public static final String HEADER_REQUEST_ID = "X-Request-Id";
    public static final String MDC_KEY = "correlationId";
    public static final int MAX_LENGTH = 100;

    private static final Pattern SAFE_CORRELATION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._:/-]+$");

    private CorrelationIdSupport() {
    }

    /**
     * Resolves a validated correlation ID from {@code X-Correlation-Id} first, then
     * {@code X-Request-Id}, or generates a new UUID when neither header is valid.
     */
    public static String resolveOrGenerate(String correlationHeader, String requestHeader) {
        String normalizedCorrelation = normalizeIfValid(correlationHeader);
        if (normalizedCorrelation != null) {
            return normalizedCorrelation;
        }
        String normalizedRequest = normalizeIfValid(requestHeader);
        if (normalizedRequest != null) {
            return normalizedRequest;
        }
        return UUID.randomUUID().toString();
    }

    /**
     * Returns the trimmed correlation ID if non-blank, within {@value #MAX_LENGTH} characters,
     * and composed strictly of safe identifier characters; otherwise returns {@code null}.
     */
    public static String normalizeIfValid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_LENGTH || !SAFE_CORRELATION_ID_PATTERN.matcher(trimmed).matches()) {
            return null;
        }
        return trimmed;
    }

    /**
     * Returns the current valid MDC correlation ID if present, otherwise {@code null}.
     */
    public static String currentFromMdc() {
        return normalizeIfValid(MDC.get(MDC_KEY));
    }

    /**
     * Returns the current valid MDC correlation ID, or generates a fresh UUID when no active
     * request context is bound.
     */
    public static String currentOrGenerate() {
        String current = currentFromMdc();
        return current != null ? current : UUID.randomUUID().toString();
    }

    /**
     * Binds {@code correlationId} (when valid) into {@link MDC} for the lifetime of the returned
     * scope, restoring or clearing any prior MDC state on close so async worker threads never leak
     * context across tasks.
     */
    public static Scope openMdcScope(String correlationId) {
        String previous = MDC.get(MDC_KEY);
        String valid = normalizeIfValid(correlationId);
        if (valid != null) {
            MDC.put(MDC_KEY, valid);
        } else {
            MDC.remove(MDC_KEY);
        }
        return new Scope(previous);
    }

    public static final class Scope implements AutoCloseable {

        private final String previous;

        private Scope(String previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous != null) {
                MDC.put(MDC_KEY, previous);
            } else {
                MDC.remove(MDC_KEY);
            }
        }
    }
}
