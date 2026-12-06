package com.tmd.backend.service.auth;

import com.tmd.backend.auth.common.JwtToken;
import com.tmd.backend.auth.provider.JwtTokenProvider;
import com.tmd.backend.common.ErrorCode;
import com.tmd.backend.exception.BaseException;
import com.tmd.backend.repository.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthServiceTest {
    private final RedisTemplate<String, Object> redis = mock(RedisTemplate.class);
    private final ValueOperations<String, Object> values = mock(ValueOperations.class);
    private final String key = Base64.getEncoder().encodeToString(
        "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8));
    private final JwtTokenProvider provider = new JwtTokenProvider(key, 60_000, 120_000);
    private final AuthService service = new AuthService(mock(UserRepository.class), redis, mock(MailService.class),
        mock(PasswordEncoder.class), provider);

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void validStoredRefreshTokenIsRotated() {
        String previous = provider.createRefreshToken("user@example.com");
        when(values.get("refresh:user@example.com")).thenReturn(previous);

        JwtToken result = service.reissue(previous);

        assertThat(provider.getAccessTokenEmail(result.getAccessToken())).isEqualTo("user@example.com");
        assertThat(provider.getRefreshTokenEmail(result.getRefreshToken())).isEqualTo("user@example.com");
        assertThat(result.getRefreshToken()).isNotEqualTo(previous);
        verify(values).set("refresh:user@example.com", result.getRefreshToken(), Duration.ofMillis(120_000));
    }

    @Test
    void accessTokenCannotBeUsedForReissue() {
        assertError(provider.createAccessToken("user@example.com"), ErrorCode.INVALID_REFRESH_TOKEN);
        verifyNoInteractions(values);
    }

    @Test
    void unregisteredAndRotatedRefreshTokensAreRejected() {
        String token = provider.createRefreshToken("user@example.com");
        assertError(token, ErrorCode.INVALID_REFRESH_TOKEN);
        when(values.get("refresh:user@example.com")).thenReturn("another-token");
        assertError(token, ErrorCode.INVALID_REFRESH_TOKEN);
        verify(values, never()).set(anyString(), any(), any(Duration.class));
    }

    @Test
    void expiredRefreshTokenHasSpecificError() {
        String expired = new JwtTokenProvider(key, -60_000, -60_000).createRefreshToken("user@example.com");
        assertError(expired, ErrorCode.EXPIRED_REFRESH_TOKEN);
        verifyNoInteractions(values);
    }

    @Test
    void missingBlankAndMalformedTokensHaveInvalidTokenError() {
        assertError(null, ErrorCode.INVALID_REFRESH_TOKEN);
        assertError(" ", ErrorCode.INVALID_REFRESH_TOKEN);
        assertError("invalid", ErrorCode.INVALID_REFRESH_TOKEN);
        verifyNoInteractions(values);
    }

    private void assertError(String token, ErrorCode expected) {
        assertThatThrownBy(() -> service.reissue(token)).isInstanceOfSatisfying(BaseException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expected));
    }
}
