package com.derekgelvez.user.controller;

import com.derekgelvez.user.model.User;
import com.derekgelvez.user.repository.UserRepository;
import com.derekgelvez.user.service.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end coverage of DELETE /users/me through the real security filter chain,
 * against an in-memory H2 database so no local Postgres is needed.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:account-deletion;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "app.email.verification-enabled=false"
})
class AccountDeletionTests {
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JwtService jwtService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @AfterEach
    void cleanUp() {
        userRepository.deleteAll();
    }

    @Test
    void deletesTheCallersAccountAndLeavesOtherAccountsAlone() throws Exception {
        String token = tokenFor(verifiedUser("ada", "ada@example.com"));
        verifiedUser("grace", "grace@example.com");

        mockMvc.perform(delete("/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Account deleted"));

        assertThat(userRepository.findByEmail("ada@example.com")).isEmpty();
        assertThat(userRepository.findByEmail("grace@example.com")).isPresent();
    }

    @Test
    void tokenOfDeletedAccountIsRejectedWith401() throws Exception {
        String token = tokenFor(verifiedUser("ada", "ada@example.com"));
        mockMvc.perform(delete("/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        mockMvc.perform(get("/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deletionWithoutATokenIsRejectedWith401() throws Exception {
        verifiedUser("ada", "ada@example.com");

        mockMvc.perform(delete("/users/me")).andExpect(status().isUnauthorized());

        assertThat(userRepository.findByEmail("ada@example.com")).isPresent();
    }

    @Test
    void malformedTokenIsRejectedWith401AndDeletesNothing() throws Exception {
        verifiedUser("ada", "ada@example.com");

        mockMvc.perform(delete("/users/me").header("Authorization", "Bearer not-a-real-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Your session has expired. Please log in again."));

        assertThat(userRepository.findByEmail("ada@example.com")).isPresent();
    }

    private User verifiedUser(String username, String email) {
        User user = new User(username, email, passwordEncoder.encode("password"));
        user.setEnabled(true);
        return userRepository.save(user);
    }

    private String tokenFor(User user) {
        return jwtService.generateToken(user.getEmail(), user);
    }
}
