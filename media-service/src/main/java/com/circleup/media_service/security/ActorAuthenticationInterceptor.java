package com.circleup.media_service.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Evaluates actor authentication before Spring MVC argument binding and {@code @Valid} body validation,
 * ensuring unauthenticated requests return {@code 401 Unauthorized} regardless of payload validity.
 */
@Component
public class ActorAuthenticationInterceptor implements HandlerInterceptor {

    public static final String AUTHENTICATED_USER_ID_ATTR =
            ActorAuthenticationInterceptor.class.getName() + ".AUTHENTICATED_USER_ID";

    private final ActorAuthenticationResolver actorAuthenticationResolver;

    public ActorAuthenticationInterceptor(ActorAuthenticationResolver actorAuthenticationResolver) {
        this.actorAuthenticationResolver = actorAuthenticationResolver;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String actorUserId = actorAuthenticationResolver.resolveAuthenticatedUserId(request);
        request.setAttribute(AUTHENTICATED_USER_ID_ATTR, actorUserId);
        return true;
    }
}
