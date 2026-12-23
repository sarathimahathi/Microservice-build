package com.circleup.calls;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Arrays;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

// Keep local guest tests separate from the invite-only member application.
@Component
public class TeamAccess extends OncePerRequestFilter {
    private final boolean members;
    private final GuestLinks links;

    TeamAccess(GuestLinks links, @Value("${circleup.members}") boolean members, @Value("${livekit.url}") String url,
               @Value("${livekit.key}") String key, @Value("${livekit.secret}") String secret) {
        this.members = members;
        this.links = links;
        if (members && ( !url.matches("wss://[A-Za-z0-9.-]+(:[0-9]+)?/?")
                || key.isBlank() || secret.isBlank() || "devkey".equals(key) || "secret".equals(secret))) {
            throw new IllegalArgumentException("Team mode needs a configured WSS LiveKit project");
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
            res.getWriter().write("{\"team\":"+members+",\"capacity\":"+CallService.MAX_PARTICIPANTS+"}");
            return;
        }
        boolean asset=req.getMethod().equals("GET") && (path.equals("/") || path.equals("/index.html")
                || path.matches("/assets/[a-zA-Z0-9_.-]+"));
        if(path.equals("/api/v1/livekit/webhook") && req.getMethod().equals("POST")) {
            chain.doFilter(req,res);
            return;
        }
        if (members) {
            if (asset) { chain.doFilter(req,res); return; }
            // Require a non-simple request from our own UI. No cross-origin grants.
            if (!"1".equals(req.getHeader("X-Circle-App")) ||
                    (req.getHeader("Sec-Fetch-Site")!=null && !"same-origin".equals(req.getHeader("Sec-Fetch-Site")))) {
                res.sendError(403); return;
            }
            boolean signIn=req.getMethod().equals("POST") && path.equals("/api/v1/account/signin");
            boolean approved=path.startsWith("/api/v1/account/") || path.startsWith("/api/v1/calls/") ||
                    path.matches("/api/v1/groups/[0-9]+/calls") || path.equals("/api/v1/demo/groups") ||
                    path.matches("/api/v1/demo/groups/[0-9]+/(members|link)");
            if(!approved || path.contains(";") || path.contains("..")) { res.sendError(403); return; }
            String session=req.getCookies()==null ? null : Arrays.stream(req.getCookies())
                    .filter(c->c.getName().equals("__Host-circle")).map(Cookie::getValue).findFirst().orElse(null);
            if(!signIn && session==null){
                res.setStatus(401); res.setContentType("application/json");
                res.getWriter().write("{\"message\":\"Please sign in.\"}");return;
            }
            chain.doFilter(new HttpServletRequestWrapper(req){
                @Override public String getHeader(String name){
                    return name.equalsIgnoreCase("Authorization")?"Bearer "+session:super.getHeader(name);
                }
                @Override public java.util.Enumeration<String> getHeaders(String name){
                    return name.equalsIgnoreCase("Authorization")?java.util.Collections.enumeration(java.util.List.of("Bearer "+session)):super.getHeaders(name);
                }
                @Override public java.util.Enumeration<String> getHeaderNames(){
                    var names=java.util.Collections.list(super.getHeaderNames());
                    if(names.stream().noneMatch("Authorization"::equalsIgnoreCase))names.add("Authorization");
                    return java.util.Collections.enumeration(names);
                }
            },res);
            return;
        }
        boolean enter = req.getMethod().equals("POST") && path.equals("/api/v1/demo/enter");
        // Only the invited identity may use these routes. Controllers still check membership.
        boolean limited = links.limited(req.getHeader("Authorization"));
        boolean allowed = path.startsWith("/api/v1/calls/") ||
                path.matches("/api/v1/groups/[0-9]+/calls") ||
                (req.getMethod().equals("GET") && (path.equals("/api/v1/demo/groups")
                    || path.matches("/api/v1/demo/groups/[0-9]+/members")));
        if (limited && !allowed && !asset && !enter) {
            res.setStatus(403);
            res.setContentType("application/json");
            res.getWriter().write("{\"message\":\"Guest access is limited to the invited group.\"}");
            return;
        }
        chain.doFilter(req,res);
    }
}
