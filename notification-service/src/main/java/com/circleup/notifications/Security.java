package com.circleup.notifications;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.*;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.web.filter.OncePerRequestFilter;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.security.config.Customizer.withDefaults;

@Configuration
class Security {
    @Bean
    SecurityFilterChain chain(HttpSecurity http, SocketTickets tickets, @Value("${app.auth}") String mode,
        @Value("${server.address}") String address,
        @Value("${spring.security.oauth2.resourceserver.jwt.audiences:}") String audience) throws Exception {
        http.csrf(c->c.disable()).sessionManagement(s->s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a->a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll().requestMatchers("/actuator/health","/actuator/health/**").permitAll()
                .requestMatchers(POST,"/api/notifications","/api/notifications/events").hasAuthority("SCOPE_notifications.write")
                .anyRequest().authenticated());
        if ("local".equals(mode) && "127.0.0.1".equals(address)) {
            http.addFilterBefore(new OncePerRequestFilter() {
                protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                        throws IOException,ServletException {
                    String user=req.getHeader("X-User-Id");
                    if(user!=null && user.matches("[a-zA-Z0-9_.@-]{1,128}")) {
                        SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(user,null,
                                List.of(new SimpleGrantedAuthority("SCOPE_notifications.write"))));
                    }
                    chain.doFilter(req,res);
                }
            },AnonymousAuthenticationFilter.class);
        } else if ("jwt".equals(mode) && !audience.isBlank()) {
            http.addFilterBefore(new OncePerRequestFilter() {
                protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
                        throws IOException,ServletException {
                    if ("/ws/notifications".equals(req.getRequestURI()) &&
                            "websocket".equalsIgnoreCase(req.getHeader("Upgrade"))) {
                        var user=tickets.take(req.getParameter("ticket"));
                        if(user!=null) SecurityContextHolder.getContext().setAuthentication(user);
                    }
                    chain.doFilter(req,res);
                }
            },AnonymousAuthenticationFilter.class);
            http.oauth2ResourceServer(o->o.jwt(withDefaults()));
        } else throw new IllegalStateException("Configure JWT issuer and audience or use local mode on 127.0.0.1");
        return http.build();
    }
}
