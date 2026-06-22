package com.payment.common.crypto;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import org.springframework.stereotype.Component;

import java.security.PublicKey;
import java.time.Instant;
import java.util.*;

/**
 * JWT Token Provider.
 * Signs JWTs using the CryptoProvider (HSM or software).
 * Verifies using public key.
 */
@Component
public class JwtTokenProvider {

    private final CryptoProvider cryptoProvider;
    private final ObjectMapper objectMapper;

    public JwtTokenProvider(CryptoProvider cryptoProvider) {
        this.cryptoProvider = cryptoProvider;
        this.objectMapper = new ObjectMapper();
    }

    /**
     * Create an access token signed by the HSM/software key.
     */
    public String createAccessToken(String subject, List<String> roles, long expirySeconds) {
        Instant now = Instant.now();
        Instant expiry = now.plusSeconds(expirySeconds);

        Map<String, Object> claims = new HashMap<>();
        claims.put("roles", roles);

        String headerJson = encodeJson(Map.of(
            "alg", "ES256",
            "typ", "JWT",
            "kid", cryptoProvider.getJwtKeyId()
        ));

        String payloadJson = encodeJson(Map.of(
            "sub", subject,
            "iat", now.getEpochSecond(),
            "exp", expiry.getEpochSecond(),
            "jti", UUID.randomUUID().toString(),
            "iss", "payment-gateway",
            "roles", roles
        ));

        String signingInput = headerJson + "." + payloadJson;
        byte[] signature = cryptoProvider.signJwt(signingInput.getBytes());

        return signingInput + "." + base64UrlEncode(signature);
    }

    /**
     * Verify an access token and extract claims.
     */
    public Optional<JwtClaims> verifyAccessToken(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) return Optional.empty();

            String signingInput = parts[0] + "." + parts[1];
            byte[] signature = base64UrlDecode(parts[2]);

            if (!cryptoProvider.verifyJwt(signingInput.getBytes(), signature)) {
                return Optional.empty();
            }

            byte[] payloadBytes = base64UrlDecode(parts[1]);
            Map<String, Object> payload = objectMapper.readValue(payloadBytes, Map.class);

            long exp = ((Number) payload.get("exp")).longValue();
            if (Instant.now().getEpochSecond() > exp) {
                return Optional.empty(); // Expired
            }

            return Optional.of(new JwtClaims(
                (String) payload.get("sub"),
                (String) payload.get("jti"),
                (List<String>) payload.get("roles"),
                Instant.ofEpochSecond(exp)
            ));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    /**
     * Create a JWS (JSON Web Signature) receipt for non-repudiation.
     */
    public String createJwsReceipt(Map<String, Object> receiptData) {
        String headerJson = encodeJson(Map.of(
            "alg", "ES256",
            "kid", cryptoProvider.getReceiptKeyId(),
            "typ", "JWS"
        ));

        String payloadJson = encodeJson(receiptData);
        String signingInput = headerJson + "." + payloadJson;
        byte[] signature = cryptoProvider.signReceipt(signingInput.getBytes());

        return signingInput + "." + base64UrlEncode(signature);
    }

    private String encodeJson(Map<String, Object> map) {
        try {
            String json = objectMapper.writeValueAsString(map);
            return base64UrlEncode(json.getBytes());
        } catch (Exception e) {
            throw new RuntimeException("JSON encoding failed", e);
        }
    }

    private String base64UrlEncode(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    private byte[] base64UrlDecode(String data) {
        return Base64.getUrlDecoder().decode(data);
    }

    // --- Inner class ---

    public record JwtClaims(
        String subject,
        String jti,
        List<String> roles,
        Instant expiresAt
    ) {}
}
