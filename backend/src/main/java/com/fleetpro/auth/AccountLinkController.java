package com.fleetpro.auth;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Public (signed-out) endpoints for invitation and password-reset links. Tokens travel in request bodies, never in
 * URLs the server logs. CSRF protection still applies.
 */
@RestController
public class AccountLinkController {

    private final AccountTokenService tokens;

    public AccountLinkController(AccountTokenService tokens) {
        this.tokens = tokens;
    }

    public record TokenBody(@NotBlank @Size(max = 100) String token) {
    }

    public record CompleteBody(@NotBlank @Size(max = 100) String token, @NotBlank String password,
            @Size(max = 150) String fullName) {
    }

    public record ForgotBody(@Size(max = 150) String username) {
    }

    @PostMapping("/api/auth/link/inspect")
    public AccountTokenService.LinkInfo inspect(@Valid @RequestBody TokenBody body) {
        return tokens.inspect(body.token());
    }

    @PostMapping("/api/auth/link/complete")
    public Map<String, String> complete(@Valid @RequestBody CompleteBody body) {
        return Map.of("username", tokens.complete(body.token(), body.password(), body.fullName()));
    }

    /** Whether self-service reset by email is possible on this installation. */
    @GetMapping("/api/auth/forgot")
    public Map<String, Boolean> forgotAvailable() {
        return Map.of("available", tokens.emailAvailable());
    }

    /** Always 202, whether or not an account matched. */
    @PostMapping("/api/auth/forgot")
    public ResponseEntity<Void> forgot(@RequestBody ForgotBody body, HttpServletRequest request) {
        tokens.forgot(body == null ? null : body.username(), request.getRemoteAddr());
        return ResponseEntity.accepted().build();
    }
}
