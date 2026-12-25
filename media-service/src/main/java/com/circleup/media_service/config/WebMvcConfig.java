package com.circleup.media_service.config;

import com.circleup.media_service.security.ActorAuthenticationInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers request interceptors for Media Service API routes.
 */
@Configuration(proxyBeanMethods = false)
public class WebMvcConfig implements WebMvcConfigurer {

    private final ActorAuthenticationInterceptor actorAuthenticationInterceptor;

    public WebMvcConfig(ActorAuthenticationInterceptor actorAuthenticationInterceptor) {
        this.actorAuthenticationInterceptor = actorAuthenticationInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(actorAuthenticationInterceptor)
                .addPathPatterns("/api/v1/**");
    }
}
