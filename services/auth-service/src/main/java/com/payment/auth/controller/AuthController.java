package com.payment.auth.controller;

import com.payment.auth.service.AuthService;
import com.payment.common.dto.*;
import com.payment.common.exception.AuthenticationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.ok(authService.register(request));
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @PostMapping("/refresh")
    public ResponseEntity<RefreshResponse> refresh(HttpServletRequest httpRequest) {
        String token = extractBearerToken(httpRequest);
        if (token == null) throw new AuthenticationException("No token provided");
        // In production: get device fingerprint from request header
        return ResponseEntity.ok(authService.refresh(token, "web"));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, String>> logout(HttpServletRequest httpRequest) {
        var claims = authService.getClaims(extractBearerToken(httpRequest));
        String userId = claims.map(c -> c.subject()).orElse("unknown");
        String refreshToken = extractBearerToken(httpRequest);
        authService.logout(userId, refreshToken);
        return ResponseEntity.ok(Map.of("message", "Logged out successfully"));
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(HttpServletRequest httpRequest) {
        String token = extractBearerToken(httpRequest);
        if (token == null) return ResponseEntity.status(401).body(Map.of("error", "No token"));
        return authService.getClaims(token)
                .map(claims -> ResponseEntity.ok(Map.of(
                    "userId", claims.subject(),
                    "roles", claims.roles(),
                    "expiresAt", claims.expiresAt().toString()
                )))
                .orElse(ResponseEntity.status(401).body(Map.of("error", "Invalid token")));
    }

    @PostMapping("/revoke-all")
    public ResponseEntity<Map<String, String>> revokeAll(HttpServletRequest httpRequest) {
        var claims = authService.getClaims(extractBearerToken(httpRequest));
        UUID userId = claims.map(c -> UUID.fromString(c.subject()))
                .orElseThrow(() -> new AuthenticationException("Invalid token"));
        authService.revokeAllSessions(userId);
        return ResponseEntity.ok(Map.of("message", "All sessions revoked"));
    }

    private String extractBearerToken(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7);
        }
        return null;
    }
}
