package com.restaurantpos.localapi.auth;

import com.restaurantpos.localapi.api.PosException;
import com.restaurantpos.localapi.auth.AuthDtos.*;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {
    private final AuthService service;

    public AuthController(AuthService service) {
        this.service = service;
    }

    @GetMapping("/setup-status")
    public SetupStatus setupStatus() {
        return service.setupStatus();
    }

    @PostMapping("/bootstrap")
    public ResponseEntity<AuthSession> bootstrap(@Valid @RequestBody BootstrapRequest request) {
        return ResponseEntity.ok(service.bootstrap(request));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthSession> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(service.login(request));
    }

    @GetMapping("/me")
    public CurrentUser me(@RequestHeader(value = "Authorization", required = false) String authorization) {
        CurrentUser user = service.authenticate(bearerToken(authorization));
        if (user == null) throw PosException.unauthorized("A valid user session is required.");
        return user;
    }

    @PostMapping("/change-password")
    public AuthSession changePassword(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @Valid @RequestBody ChangePasswordRequest request
    ) {
        return service.changePassword(bearerToken(authorization), request);
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
        @RequestHeader(value = "Authorization", required = false) String authorization
    ) {
        service.logout(bearerToken(authorization));
        return ResponseEntity.noContent().build();
    }

    private static String bearerToken(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return null;
        return authorization.substring(7).trim();
    }
}
