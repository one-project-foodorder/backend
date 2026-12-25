package com.foodorder.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/** Origin is an additional browser boundary, not authentication or a substitute for CSRF. */
final class AuthOriginFilter extends OncePerRequestFilter {
    private final Set<String> allowedOrigins;
    private final ApiSecurityErrors errors;

    AuthOriginFilter(Set<String> allowedOrigins, ApiSecurityErrors errors) {
        this.allowedOrigins = Set.copyOf(allowedOrigins);
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getMethod().equals("POST")
                || !request.getRequestURI().startsWith(request.getContextPath() + "/api/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var origins = Collections.list(request.getHeaders("Origin"));
        var csrfHeaders = Collections.list(request.getHeaders("X-CSRF-Token"));
        // Both local proxies preserve Host. Do not trust arbitrary forwarded headers.
        String target = request.getScheme() + "://" + request.getServerName();
        int port = request.getServerPort();
        if (!(request.getScheme().equals("http") && port == 80)
                && !(request.getScheme().equals("https") && port == 443)) {
            target += ":" + port;
        }
        if (origins.size() != 1 || !allowedOrigins.contains(origins.getFirst())
                || !target.equals(origins.getFirst()) || csrfHeaders.size() != 1
                || csrfHeaders.getFirst().isBlank()) {
            errors.denied(response, true);
            return;
        }
        chain.doFilter(request, response);
    }
}
