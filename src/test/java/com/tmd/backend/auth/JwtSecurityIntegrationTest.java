package com.tmd.backend.auth;

import com.tmd.backend.auth.filter.JwtAuthenticationFilter;
import com.tmd.backend.auth.handler.JwtAuthenticationEntryPoint;
import com.tmd.backend.auth.provider.JwtTokenProvider;
import com.tmd.backend.config.SecurityConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Base64;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringJUnitWebConfig(classes = {SecurityConfig.class, JwtSecurityIntegrationTest.TestConfig.class})
class JwtSecurityIntegrationTest {
    @Autowired WebApplicationContext context;
    @Autowired JwtTokenProvider provider;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void protectedApiAcceptsAccessToken() throws Exception {
        mvc.perform(get("/test/protected").header("Authorization", "Bearer " + provider.createAccessToken("user@example.com")))
            .andExpect(status().isOk()).andExpect(content().string("user@example.com"));
    }

    @Test
    void protectedApiRejectsRefreshToken() throws Exception {
        mvc.perform(get("/test/protected").header("Authorization", "Bearer " + provider.createRefreshToken("user@example.com")))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void absentEmptyAndMalformedTokensCannotAuthenticate() throws Exception {
        mvc.perform(get("/test/protected")).andExpect(status().isUnauthorized());
        mvc.perform(get("/test/protected").header("Authorization", "Bearer "))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/test/protected").header("Authorization", "Bearer invalid"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void publicApiStillWorksWhenTokenIsInvalid() throws Exception {
        mvc.perform(get("/places/test-public").header("Authorization", "Bearer invalid"))
            .andExpect(status().isOk()).andExpect(content().string("public"));
    }

    @Test
    void socialLoginEndpointDoesNotRedirectToAnExternalProvider() throws Exception {
        mvc.perform(get("/oauth2/authorization/google")).andExpect(status().isUnauthorized());
    }

    @Configuration
    @EnableWebMvc
    static class TestConfig {
        @Bean JwtTokenProvider jwtTokenProvider() {
            String key = Base64.getEncoder().encodeToString(
                "01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8));
            return new JwtTokenProvider(key, 60_000, 120_000);
        }
        @Bean JwtAuthenticationFilter jwtAuthenticationFilter(JwtTokenProvider provider) {
            return new JwtAuthenticationFilter(provider);
        }
        @Bean JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint() {
            return new JwtAuthenticationEntryPoint(new ObjectMapper());
        }
        @Bean TestController testController() { return new TestController(); }
    }

    @RestController
    static class TestController {
        @GetMapping("/test/protected") String protectedApi(Principal principal) { return principal.getName(); }
        @GetMapping("/places/test-public") String publicApi() { return "public"; }
    }
}
