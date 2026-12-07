package com.derekgelvez.user;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

/** Needs a real database and every required env var (see .env.example), so it only runs when DB_URL is set. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "DB_URL", matches = ".+")
class UserApplicationTests {

    @Test
    void contextLoads() {
    }

}
