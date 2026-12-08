package com.fleetpro.auth;

import java.io.IOException;

import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Refuses login attempts with HTTP 429 while {@link LoginAttemptService} reports a lock. */
public class LoginRateLimitFilter extends OncePerRequestFilter {

    private final LoginAttemptService attempts;
    private final JsonResponses json;

    public LoginRateLimitFilter(LoginAttemptService attempts, JsonResponses json) {
        this.attempts = attempts;
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !("POST".equals(request.getMethod()) && SecurityPaths.LOGIN.equals(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long seconds = attempts.secondsLocked(request.getRemoteAddr(), request.getParameter("username"));
        if (seconds > 0) {
            long minutes = Math.max(1, (seconds + 59) / 60);
            response.setHeader("Retry-After", Long.toString(seconds));
            json.error(request, response, HttpStatus.TOO_MANY_REQUESTS,
                    "Too many failed sign-in attempts. Try again in " + minutes + " minute(s).");
            return;
        }
        chain.doFilter(request, response);
    }
}
