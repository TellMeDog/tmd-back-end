package com.tmd.backend.auth.provider;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.UUID;

@Component
public class JwtTokenProvider {

    private final SecretKey secretKey;

    private static final String TOKEN_TYPE = "token_type";
    private final long accessExpiration;
    private final long refreshExpiration;

    public JwtTokenProvider(@Value("${jwt.secret-key}") String secretKey,
                            @Value("${jwt.access-expiration}") long accessExpiration,
                            @Value("${jwt.refresh-expiration}") long refreshExpiration){
        byte[] keyBytes = Decoders.BASE64.decode(secretKey);
        this.secretKey=Keys.hmacShaKeyFor(keyBytes);
        this.accessExpiration = accessExpiration;
        this.refreshExpiration = refreshExpiration;
    }

    public String createAccessToken(String email){
        return createToken(email, accessExpiration, "ACCESS");
    }

    public String createRefreshToken(String email){
        return createToken(email, refreshExpiration, "REFRESH");
    }

    private String createToken(String email, long expiration, String type){
        Date now = new Date();

        return Jwts.builder()
            .subject(email)
            .claim(TOKEN_TYPE, type)
            .id(UUID.randomUUID().toString())
            .issuedAt(now)
            .expiration(new Date(now.getTime() + expiration))
            .signWith(secretKey)
            .compact();
    }

    private String getEmail(String token, String expectedType){
        Claims claims = Jwts.parser()
            .verifyWith(secretKey)
            .require(TOKEN_TYPE, expectedType)
            .build()
            .parseSignedClaims(token)
            .getPayload();
        if (claims.getExpiration() == null || claims.getSubject() == null || claims.getSubject().isBlank()) {
            throw new JwtException("Token expiration and subject are required");
        }
        return claims.getSubject();
    }

    public String getAccessTokenEmail(String token) {
        return getEmail(token, "ACCESS");
    }

    public String getRefreshTokenEmail(String token) {
        return getEmail(token, "REFRESH");
    }

    public long getRefreshExpiration(){
        return refreshExpiration;
    }
}
