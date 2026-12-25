package com.circleup.media_service.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Extracts and validates {@code X-Correlation-Id} / {@code X-Request-Id} headers (or generates a UUID),
 * binds the normalized value into {@code MDC} for the duration of the request, echoes
 * {@code X-Correlation-Id} in the response, and guarantees cleanup on completion.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String correlationId = CorrelationIdSupport.resolveOrGenerate(
                request.getHeader(CorrelationIdSupport.HEADER_CORRELATION_ID),
                request.getHeader(CorrelationIdSupport.HEADER_REQUEST_ID)
        );

        try (CorrelationIdSupport.Scope ignored = CorrelationIdSupport.openMdcScope(correlationId)) {
            response.setHeader(CorrelationIdSupport.HEADER_CORRELATION_ID, correlationId);
            filterChain.doFilter(request, response);
        }
    }
}
