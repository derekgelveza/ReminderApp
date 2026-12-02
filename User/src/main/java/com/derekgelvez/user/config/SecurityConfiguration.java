package com.derekgelvez.user.config;

import com.derekgelvez.user.repository.UserRepository;
import com.derekgelvez.user.security.JwtService;
import com.derekgelvez.user.security.RateLimitService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.context.SecurityContextHolderFilter;

/**
 * Stateless API security.
 *
 * - Only /auth/** and GET /health are public; everything else needs a valid access token.
 * - No sessions, no cookies, no form login or HTTP Basic. CSRF protection is off because no
 *   cookie or ambient credential exists for a browser to send; the bearer token must be
 *   attached explicitly.
 * - No CORS configuration: the client is a native iOS app, so browsers on other sites
 *   can't call this API at all.
 * - Unknown routes are denied, not opened.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtService jwtService, UserRepository users,
                                                   RateLimitService rateLimits) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/**").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/users/**", "/api/**").authenticated()
                        .anyRequest().denyAll()
                )
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) ->
                                RequestGuardFilter.write(res, 401, "UNAUTHORIZED", "Sign in to continue."))
                        .accessDeniedHandler((req, res, ex) ->
                                RequestGuardFilter.write(res, 403, "FORBIDDEN", "Not allowed."))
                )
                .headers(h -> h
                        .contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .httpStrictTransportSecurity(hsts -> hsts.includeSubDomains(true).maxAgeInSeconds(31_536_000))
                )
                .addFilterBefore(new RequestGuardFilter(rateLimits), SecurityContextHolderFilter.class)
                .addFilterBefore(new JwtAuthenticationFilter(jwtService, users), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /** bcrypt, cost 12 (~250 ms). Raise as hardware gets faster; old hashes upgrade on next login. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /**
     * Spring Boot would otherwise create a default in-memory user with a generated password.
     * Login is handled by AuthenticationService, so this manager rejects everything.
     */
    @Bean
    public AuthenticationManager authenticationManager() {
        return authentication -> {
            throw new BadCredentialsException("Not supported");
        };
    }
}
