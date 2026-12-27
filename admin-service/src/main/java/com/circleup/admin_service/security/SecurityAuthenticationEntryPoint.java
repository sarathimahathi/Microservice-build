package com.circleup.admin_service.security;

import com.circleup.admin_service.config.CorrelationIdSupport;
import com.circleup.admin_service.exception.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Emits sanitized 401 JSON responses when Bearer authentication is missing,
 * malformed, expired, or otherwise rejected.
 */
@Component
public class SecurityAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private static final Logger log = LoggerFactory.getLogger(SecurityAuthenticationEntryPoint.class);

    private final ObjectMapper objectMapper;

    public SecurityAuthenticationEntryPoint(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException {
        boolean invalidToken = authException instanceof InvalidBearerTokenException;
        String code = invalidToken ? "INVALID_TOKEN" : "AUTHENTICATION_REQUIRED";
        String message = invalidToken
                ? "The supplied access token is invalid or expired."
                : "Authentication is required to access this resource.";

        log.warn("Rejected unauthenticated request path={} reason={}",
                request.getRequestURI(), authException.getClass().getSimpleName());

        ApiErrorResponse payload = ApiErrorResponse.of(
                HttpStatus.UNAUTHORIZED.value(),
                HttpStatus.UNAUTHORIZED.getReasonPhrase(),
                code,
                message,
                request.getRequestURI(),
                CorrelationIdSupport.currentCorrelationId(request)
        );

        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), payload);
    }
}
