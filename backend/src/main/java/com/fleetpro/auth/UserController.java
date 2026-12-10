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

    public UserController(UserService userService) {
        this.userService = userService;
    }

    public record CreateUser(@NotBlank @Size(max = 100) String username, @Size(max = 150) String fullName,
            @Size(max = 150) String email, @NotNull Role role, @NotBlank String password) {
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
    public UserService.UserView create(@Valid @RequestBody CreateUser body, Authentication auth) {
        return userService.create(body.username(), body.fullName(), body.email(), body.role(), body.password(),
                auth.getName());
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
