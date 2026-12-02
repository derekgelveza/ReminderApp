package com.derekgelvez.user.controller;

import com.derekgelvez.user.model.User;
import com.derekgelvez.user.repository.UserRepository;
import com.derekgelvez.user.service.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Rate limiting, lockout, generic auth errors and DTO responses, through the real security chain. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:auth-security;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "app.email.verification-enabled=false",
        "app.auth.rate-limit.max-requests=10"
})
class AuthSecurityTests {
    private static final String INVALID_CREDENTIALS = "Invalid email or password";

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;

    private MockMvc mockMvc;
    // Each test uses its own client IP so the rate limiter doesn't carry over between tests.
    private static int nextIp = 1;
    private String clientIp;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        clientIp = "10.0.0." + nextIp++;
    }

    @AfterEach
    void cleanUp() {
        userRepository.deleteAll();
    }

    @Test
    void unknownEmailAndWrongPasswordGetIdenticalResponses() throws Exception {
        verifiedUser("ada", "ada@example.com", "correct-password");

        login("nobody@example.com", "whatever")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(INVALID_CREDENTIALS));
        login("ada@example.com", "wrong-password")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(INVALID_CREDENTIALS));
    }

    @Test
    void accountLocksAfterFiveFailuresEvenForTheRightPasswordThenUnlocks() throws Exception {
        verifiedUser("ada", "ada@example.com", "correct-password");

        for (int i = 0; i < 5; i++) {
            login("ada@example.com", "wrong-password").andExpect(status().isUnauthorized());
        }
        login("ada@example.com", "correct-password")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(INVALID_CREDENTIALS));

        User locked = userRepository.findByEmail("ada@example.com").orElseThrow();
        assertThat(locked.getLockedUntil()).isAfter(LocalDateTime.now());

        // Simulate the lockout period passing.
        locked.setLockedUntil(LocalDateTime.now().minusMinutes(1));
        userRepository.save(locked);

        login("ada@example.com", "correct-password")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
        User unlocked = userRepository.findByEmail("ada@example.com").orElseThrow();
        assertThat(unlocked.getLockedUntil()).isNull();
        assertThat(unlocked.getFailedLoginAttempts()).isZero();
    }

    @Test
    void authEndpointsAreRateLimitedPerClientIp() throws Exception {
        for (int i = 0; i < 10; i++) {
            login("nobody@example.com", "whatever").andExpect(status().isUnauthorized());
        }
        login("nobody@example.com", "whatever")
                .andExpect(status().isTooManyRequests());

        clientIp = "10.9.9.9";
        login("nobody@example.com", "whatever").andExpect(status().isUnauthorized());
    }

    @Test
    void signupWithRegisteredEmailLooksLikeANewSignupAndChangesNothing() throws Exception {
        User existing = verifiedUser("ada", "ada@example.com", "correct-password");
        String originalHash = existing.getPassword();

        String newSignupMessage = signup("grace", "grace@example.com", "pw")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String existingEmailMessage = signup("someone", "ada@example.com", "attacker-password")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(existingEmailMessage).isEqualTo(newSignupMessage);
        assertThat(userRepository.findByEmail("ada@example.com").orElseThrow().getPassword()).isEqualTo(originalHash);
        assertThat(userRepository.findByUsername("someone")).isEmpty();
    }

    @Test
    void verificationCodeIsBurnedAfterFiveWrongGuesses() throws Exception {
        User user = new User("ada", "ada@example.com", passwordEncoder.encode("pw"));
        user.setVerificationCode("123456");
        user.setVerificationCodeExpiresAt(LocalDateTime.now().plusMinutes(15));
        userRepository.save(user);

        for (int i = 0; i < 5; i++) {
            verify("ada@example.com", "000000").andExpect(status().isBadRequest());
        }
        verify("ada@example.com", "123456")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid or expired verification code"));

        assertThat(userRepository.findByEmail("ada@example.com").orElseThrow().isEnabled()).isFalse();
    }

    @Test
    void currentUserEndpointReturnsOnlyPublicFields() throws Exception {
        User user = verifiedUser("ada", "ada@example.com", "pw");
        String token = jwtService.generateToken(user.getEmail(), user);

        mockMvc.perform(get("/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("ada"))
                .andExpect(jsonPath("$.email").value("ada@example.com"))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.enabled").doesNotExist())
                .andExpect(jsonPath("$.authorities").doesNotExist())
                .andExpect(jsonPath("$.failedLoginAttempts").doesNotExist());
    }

    private User verifiedUser(String username, String email, String password) {
        User user = new User(username, email, passwordEncoder.encode(password));
        user.setEnabled(true);
        return userRepository.save(user);
    }

    private ResultActions login(String email, String password) throws Exception {
        return postJson("/auth/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password));
    }

    private ResultActions signup(String username, String email, String password) throws Exception {
        return postJson("/auth/signup",
                "{\"username\":\"%s\",\"email\":\"%s\",\"password\":\"%s\"}".formatted(username, email, password));
    }

    private ResultActions verify(String email, String code) throws Exception {
        return postJson("/auth/verify", "{\"email\":\"%s\",\"verificationCode\":\"%s\"}".formatted(email, code));
    }

    private ResultActions postJson(String path, String body) throws Exception {
        return mockMvc.perform(post(path).with(fromIp(clientIp))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static RequestPostProcessor fromIp(String ip) {
        return request -> {
            request.setRemoteAddr(ip);
            return request;
        };
    }
}
