package com.derekgelvez.user.security;

import com.derekgelvez.user.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

/**
 * Short-lived access tokens (HS256).
 *
 * - Algorithm is fixed by the key type; unsigned ("alg":"none") tokens are rejected by jjwt 0.12.
 * - iss and aud are required, so a token minted for another service can't be replayed here.
 * - "ver" carries the user's token version. Logout-all, password change, reset and account
 *   deletion bump the version in the database, which kills every outstanding access token
 *   immediately (the filter compares it on every request).
 */
@Service
public class JwtService {
    public record AccessClaims(UUID userId, int tokenVersion) {
    }

    private final SecretKey key;
    private final String issuer;
    private final String audience;
    private final Duration ttl;

    public JwtService(AppProperties properties) {
        AppProperties.Security s = properties.security();
        this.key = Keys.hmacShaKeyFor(Secrets.decodeKey(s.jwtSecret(), "JWT_SECRET", 32));
        this.issuer = s.jwtIssuer();
        this.audience = s.jwtAudience();
        this.ttl = s.accessTokenTtl();
    }

    public String issue(UUID userId, int tokenVersion) {
        Instant now = Instant.now();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(userId.toString())
                .issuer(issuer)
                .audience().add(audience).and()
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .claim("ver", tokenVersion)
                .claim("typ", "access")
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    public long ttlSeconds() {
        return ttl.toSeconds();
    }

    /** @return the claims if the token is authentic and current; empty for anything else. */
    public Optional<AccessClaims> parse(String token) {
        if (token == null || token.length() > 4096) {
            return Optional.empty();
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(issuer)
                    .requireAudience(audience)
                    .require("typ", "access")
                    .clockSkewSeconds(30)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            Integer ver = claims.get("ver", Integer.class);
            if (ver == null || claims.getSubject() == null || claims.getExpiration() == null) {
                return Optional.empty();
            }
            return Optional.of(new AccessClaims(UUID.fromString(claims.getSubject()), ver));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
