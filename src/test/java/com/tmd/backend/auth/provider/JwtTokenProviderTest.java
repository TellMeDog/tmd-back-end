package com.tmd.backend.auth.provider;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenProviderTest {
    private static final byte[] KEY_BYTES = "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8);
    private static final String KEY = Base64.getEncoder().encodeToString(KEY_BYTES);
    private final JwtTokenProvider provider = new JwtTokenProvider(KEY, 60_000, 120_000);

    @Test
    void eachTokenCanOnlyBeUsedForItsIntendedPurpose() {
        String access = provider.createAccessToken("user@example.com");
        String refresh = provider.createRefreshToken("user@example.com");

        assertThat(provider.getAccessTokenEmail(access)).isEqualTo("user@example.com");
        assertThat(provider.getRefreshTokenEmail(refresh)).isEqualTo("user@example.com");
        assertThatThrownBy(() -> provider.getAccessTokenEmail(refresh)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> provider.getRefreshTokenEmail(access)).isInstanceOf(JwtException.class);
    }

    @Test
    void legacyTokensWithoutPurposeAreRejected() {
        String legacy = Jwts.builder().subject("user@example.com")
            .expiration(new Date(System.currentTimeMillis() + 60_000))
            .signWith(Keys.hmacShaKeyFor(KEY_BYTES)).compact();

        assertThatThrownBy(() -> provider.getAccessTokenEmail(legacy)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> provider.getRefreshTokenEmail(legacy)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokensWithoutExpirationOrSubjectAreRejected() {
        String noExpiration = Jwts.builder().subject("user@example.com").claim("token_type", "ACCESS")
            .signWith(Keys.hmacShaKeyFor(KEY_BYTES)).compact();
        String noSubject = Jwts.builder().claim("token_type", "REFRESH")
            .expiration(new Date(System.currentTimeMillis() + 60_000))
            .signWith(Keys.hmacShaKeyFor(KEY_BYTES)).compact();

        assertThatThrownBy(() -> provider.getAccessTokenEmail(noExpiration)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> provider.getRefreshTokenEmail(noSubject)).isInstanceOf(JwtException.class);
    }

    @Test
    void expiredAndForeignSignedTokensAreRejected() {
        JwtTokenProvider expired = new JwtTokenProvider(KEY, -60_000, -60_000);
        String otherKey = Base64.getEncoder().encodeToString(
            "another-signing-key-01234567890123".getBytes(StandardCharsets.UTF_8));
        JwtTokenProvider foreign = new JwtTokenProvider(otherKey, 60_000, 120_000);

        assertThatThrownBy(() -> provider.getAccessTokenEmail(expired.createAccessToken("user@example.com")))
            .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> provider.getRefreshTokenEmail(expired.createRefreshToken("user@example.com")))
            .isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> provider.getAccessTokenEmail(foreign.createAccessToken("user@example.com")))
            .isInstanceOf(JwtException.class);
    }

    @Test
    void refreshTokensHaveUniqueIdsEvenWhenIssuedAtTheSameTime() {
        assertThat(provider.createRefreshToken("user@example.com"))
            .isNotEqualTo(provider.createRefreshToken("user@example.com"));
    }
}
