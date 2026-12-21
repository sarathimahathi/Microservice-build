package com.circleup.calls;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

// A separate access code protects every API when running the temporary team demo.
@Component
public class TeamAccess extends OncePerRequestFilter {
    private final String code;

    TeamAccess(@Value("${circleup.team-code}") String code, @Value("${livekit.url}") String url,
               @Value("${livekit.key}") String key, @Value("${livekit.secret}") String secret) {
        this.code = code;
        if (!code.isEmpty() && (code.length()<12 || !url.matches("wss://[A-Za-z0-9.-]+(:[0-9]+)?/?")
                || key.isBlank() || secret.isBlank() || "devkey".equals(key) || "secret".equals(secret))) {
            throw new IllegalArgumentException("Team mode needs a strong team code and a configured WSS LiveKit project");
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        res.setHeader("Referrer-Policy","no-referrer");
        res.setHeader("X-Frame-Options","DENY");
        res.setHeader("X-Content-Type-Options","nosniff");
        res.setHeader("Cache-Control","no-store");
        String path=req.getServletPath();
        if (path.equals("/api/v1/setup") && req.getMethod().equals("GET")) {
            res.setContentType("application/json");
            res.getWriter().write("{\"team\":"+!code.isEmpty()+",\"capacity\":"+CallService.MAX_PARTICIPANTS+"}");
            return;
        }
        boolean asset=req.getMethod().equals("GET") && (path.equals("/") || path.equals("/index.html")
                || path.matches("/assets/[a-zA-Z0-9_.-]+"));
        if (!code.isEmpty() && !asset) {
            String supplied=req.getHeader("X-Team-Code");
            if (supplied==null || !MessageDigest.isEqual(code.getBytes(StandardCharsets.UTF_8),
                    supplied.getBytes(StandardCharsets.UTF_8))) {
                res.setStatus(403);
                res.setContentType("application/json");
                res.getWriter().write("{\"message\":\"Enter the current team code from your host.\"}");
                return;
            }
        }
        chain.doFilter(req,res);
    }
}
