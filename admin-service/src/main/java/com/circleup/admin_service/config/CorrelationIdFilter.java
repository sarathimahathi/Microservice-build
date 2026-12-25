package com.circleup.admin_service.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs ahead of the security filter chain to attach a validated or generated
 * {@code X-Correlation-Id} to MDC logs and the HTTP response.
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
                request.getHeader(CorrelationIdSupport.HEADER_NAME)
        );
        request.setAttribute(CorrelationIdSupport.REQUEST_ATTRIBUTE, correlationId);
        MDC.put(CorrelationIdSupport.MDC_KEY, correlationId);
        response.setHeader(CorrelationIdSupport.HEADER_NAME, correlationId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(CorrelationIdSupport.MDC_KEY);
        }
    }
}
