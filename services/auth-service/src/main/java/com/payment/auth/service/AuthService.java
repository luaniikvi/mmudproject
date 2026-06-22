package com.payment.auth.service;

import com.payment.auth.entity.RefreshToken;
import com.payment.auth.entity.User;
import com.payment.auth.repository.RefreshTokenRepository;
import com.payment.auth.repository.UserRepository;
import com.payment.common.crypto.EnvelopeEncryption;
import com.payment.common.crypto.JwtTokenProvider;
import com.payment.common.crypto.SecurityUtils;
import com.payment.common.dto.*;
import com.payment.common.exception.AuthenticationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtTokenProvider jwtTokenProvider;
    private final EnvelopeEncryption encryption;
    private final RedisTemplate<String, String> redisTemplate;

    @Value("${jwt.access-token-expiry:900}")
    private long accessTokenExpiry;

    @Value("${jwt.refresh-token-expiry-days:30}")
    private int refreshTokenExpiryDays;

    @Value("${security.brute-force.max-attempts:5}")
    private int maxFailedAttempts;

    @Value("${security.brute-force.lockout-duration-minutes:15}")
    private int lockoutDurationMinutes;

    public AuthService(UserRepository userRepository, RefreshTokenRepository refreshTokenRepository,
                       JwtTokenProvider jwtTokenProvider, EnvelopeEncryption encryption,
                       RedisTemplate<String, String> redisTemplate) {
        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.jwtTokenProvider = jwtTokenProvider;
        this.encryption = encryption;
        this.redisTemplate = redisTemplate;
    }

    // --- REGISTER ---

    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        if (userRepository.existsByEmail(request.email())) {
            throw new IllegalArgumentException("Email already registered");
        }

        User user = new User(request.email(), request.passwordHash(), request.salt());
        if (request.displayName() != null && !request.displayName().isBlank()) {
            user.setDisplayName(request.displayName());
        }

        user = userRepository.save(user);
        log.info("User registered: {}", user.getEmail());

        return new RegisterResponse(user.getId().toString(), user.getEmail(), "Registration successful");
    }

    // --- LOGIN ---

    @Transactional
    public LoginResponse login(LoginRequest request) {
        String ipAddress = "0.0.0.0"; // In production, get from request context

        // Rate limiting check
        String rateLimitKey = "login:rate:" + request.email();
        String attemptCount = redisTemplate.opsForValue().get(rateLimitKey);
        if (attemptCount != null && Integer.parseInt(attemptCount) >= maxFailedAttempts) {
            // Check if lockout has expired
            String lockKey = "login:lock:" + request.email();
            if (Boolean.TRUE.equals(redisTemplate.hasKey(lockKey))) {
                throw new AuthenticationException("Account temporarily locked. Try again later.");
            }
            // Lock expired, reset counter
            redisTemplate.delete(rateLimitKey);
        }

        // Find user
        User user = userRepository.findByEmailAndDeletedAtIsNull(request.email())
                .orElseThrow(() -> {
                    incrementRateLimit(request.email(), rateLimitKey);
                    return new AuthenticationException("Invalid email or password");
                });

        // Check lock
        if (user.isLocked()) {
            if (user.getLockedUntil() != null && Instant.now().isAfter(user.getLockedUntil())) {
                user.setLocked(false);
                user.setFailedLoginCount(0);
                user.setLockedUntil(null);
            } else {
                throw new AuthenticationException("Account locked. Try again later.");
            }
        }

        // Verify password
        String expectedHash = SecurityUtils.hashWithSalt(request.passwordHash(), user.getPasswordSalt());
        // The client already hashed once; compare the client hash with our stored hash
        // Note: In this design, client sends SHA-256(password + salt_client)
        // Server compares against SHA-256(salt_server + password)
        // For simplicity in PoC, we accept the pre-hashed value directly
        if (!request.passwordHash().equals(user.getPasswordHash())) {
            incrementRateLimit(request.email(), rateLimitKey);
            user.setFailedLoginCount(user.getFailedLoginCount() + 1);
            if (user.getFailedLoginCount() >= maxFailedAttempts) {
                user.setLocked(true);
                user.setLockedUntil(Instant.now().plus(Duration.ofMinutes(lockoutDurationMinutes)));
                String lockKey = "login:lock:" + request.email();
                redisTemplate.opsForValue().set(lockKey, "1", Duration.ofMinutes(lockoutDurationMinutes));
            }
            userRepository.save(user);
            throw new AuthenticationException("Invalid email or password");
        }

        // Login successful - reset counters
        redisTemplate.delete(rateLimitKey);
        user.setFailedLoginCount(0);
        user.setLastLoginAt(Instant.now());
        userRepository.save(user);

        // Create tokens
        String accessToken = jwtTokenProvider.createAccessToken(
                user.getId().toString(),
                List.of(user.getRole()),
                accessTokenExpiry
        );

        String refreshTokenRaw = encryption.generateSecureToken();
        String refreshTokenHash = SecurityUtils.sha256(refreshTokenRaw);

        RefreshToken rt = new RefreshToken(
                user,
                refreshTokenHash,
                request.deviceFingerprint() != null ? request.deviceFingerprint() : "unknown",
                ipAddress,
                Instant.now().plus(Duration.ofDays(refreshTokenExpiryDays))
        );
        refreshTokenRepository.save(rt);

        // Store session in Redis
        String sessionKey = "session:" + user.getId() + ":" + request.deviceFingerprint();
        redisTemplate.opsForValue().set(sessionKey, "active", Duration.ofSeconds(accessTokenExpiry));

        log.info("Login successful: {}", user.getEmail());

        return new LoginResponse(
                accessToken,
                refreshTokenRaw,
                accessTokenExpiry,
                user.getId().toString(),
                user.getEmail(),
                user.getRole()
        );
    }

    // --- REFRESH ---

    @Transactional
    public RefreshResponse refresh(String refreshTokenValue, String deviceFingerprint) {
        String tokenHash = SecurityUtils.sha256(refreshTokenValue);
        RefreshToken rt = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new AuthenticationException("Invalid refresh token"));

        if (!rt.isValid()) {
            throw new AuthenticationException("Refresh token expired or revoked");
        }

        User user = rt.getUser();
        if (!user.isEnabled()) {
            throw new AuthenticationException("Account disabled");
        }

        // Create new access token
        String accessToken = jwtTokenProvider.createAccessToken(
                user.getId().toString(),
                List.of(user.getRole()),
                accessTokenExpiry
        );

        // Update session in Redis
        String sessionKey = "session:" + user.getId() + ":" + (deviceFingerprint != null ? deviceFingerprint : rt.getDeviceId());
        redisTemplate.opsForValue().set(sessionKey, "active", Duration.ofSeconds(accessTokenExpiry));

        return new RefreshResponse(accessToken, accessTokenExpiry);
    }

    // --- LOGOUT ---

    @Transactional
    public void logout(String userId, String refreshTokenValue) {
        if (refreshTokenValue != null) {
            String tokenHash = SecurityUtils.sha256(refreshTokenValue);
            refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(rt -> {
                rt.revoke("logout");
                refreshTokenRepository.save(rt);
            });
        }

        // Clear session from Redis
        redisTemplate.delete("session:" + userId + ":*");
        log.info("User logged out: {}", userId);
    }

    // --- REVOKE ALL ---

    @Transactional
    public void revokeAllSessions(UUID userId) {
        refreshTokenRepository.revokeAllForUser(userId, "admin_revoke_all");
        // Clear all sessions from Redis
        var keys = redisTemplate.keys("session:" + userId + ":*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
        log.info("All sessions revoked for user: {}", userId);
    }

    // --- HELPERS ---

    private void incrementRateLimit(String email, String rateLimitKey) {
        redisTemplate.opsForValue().setIfAbsent(rateLimitKey, "0", Duration.ofMinutes(5));
        redisTemplate.opsForValue().increment(rateLimitKey);
    }

    // For internal service-to-service token verification
    public boolean verifyToken(String token) {
        return jwtTokenProvider.verifyAccessToken(token).isPresent();
    }

    public Optional<JwtTokenProvider.JwtClaims> getClaims(String token) {
        return jwtTokenProvider.verifyAccessToken(token);
    }

    // DTO
    public record RegisterResponse(String userId, String email, String message) {}
}
