package com.fleetpro.auth;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** User administration (USERS_MANAGE, enforced in SecurityConfig; scoped to the session's organization). Password hashes are never returned. */
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final AccountTokenService tokens;
    private final AppUserRepository users;

    public UserController(UserService userService, AccountTokenService tokens, AppUserRepository users) {
        this.userService = userService;
        this.tokens = tokens;
        this.users = users;
    }

    /** A new user, plus the invitation link when no password was given (shown once to the administrator). */
    public record CreatedUser(long id, String username, String fullName, String email, Role role, String roleLabel,
            boolean enabled, java.time.OffsetDateTime lastLoginAt, boolean invitationPending,
            AccountTokenService.IssuedLink invitation) {
    }

    public record CreateUser(@NotBlank @Size(max = 100) String username, @Size(max = 150) String fullName,
            @Size(max = 150) String email, @NotNull Role role, String password) {
    }

    public record UpdateUser(@Size(max = 150) String fullName, @Size(max = 150) String email, Role role,
            Boolean enabled, String password) {
    }

    @GetMapping
    public List<UserService.UserView> list() {
        return userService.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedUser create(@Valid @RequestBody CreateUser body, Authentication auth) {
        UserService.UserView u = userService.create(body.username(), body.fullName(), body.email(), body.role(),
                body.password(), auth.getName());
        AccountTokenService.IssuedLink invitation = u.invitationPending()
                ? tokens.issue(users.findById(u.id()).orElseThrow(), AccountTokenService.Purpose.INVITE, auth.getName())
                : null;
        return new CreatedUser(u.id(), u.username(), u.fullName(), u.email(), u.role(), u.roleLabel(), u.enabled(),
                u.lastLoginAt(), u.invitationPending(), invitation);
    }

    /** A new invitation link (for a pending user) or a password reset link (for anyone else). */
    @PostMapping("/{id}/link")
    public AccountTokenService.IssuedLink link(@PathVariable long id, Authentication auth) {
        AppUser user = userService.forLink(id, auth.getName());
        return tokens.issue(user, user.isInvitationPending() ? AccountTokenService.Purpose.INVITE
                : AccountTokenService.Purpose.RESET, auth.getName());
    }

    @PutMapping("/{id}")
    public UserService.UserView update(@PathVariable long id, @Valid @RequestBody UpdateUser body, Authentication auth) {
        return userService.update(id, body.fullName(), body.email(), body.role(), body.enabled(), body.password(), auth.getName());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id, Authentication auth) {
        userService.delete(id, auth.getName());
    }
}
