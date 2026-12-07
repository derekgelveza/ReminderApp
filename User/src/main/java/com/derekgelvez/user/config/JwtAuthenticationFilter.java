package com.derekgelvez.user.config;

import com.derekgelvez.user.repository.UserRepository;
import com.derekgelvez.user.security.AuthenticatedUser;
import com.derekgelvez.user.security.JwtService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Authenticates "Authorization: Bearer <jwt>". A token is accepted only if it is validly
 * signed, unexpired, has our issuer/audience, AND the user still exists, is verified and
 * has the same token version. Any failure just leaves the request anonymous; protected
 * endpoints then answer 401 through the entry point. Exceptions never leak details.
 *
 * Not a @Component on purpose: it's registered once, inside the security chain only,
 * instead of also being auto-registered as a servlet filter.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final JwtService jwtService;
    private final UserRepository users;

    public JwtAuthenticationFilter(JwtService jwtService, UserRepository users) {
        this.jwtService = jwtService;
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ") && SecurityContextHolder.getContext().getAuthentication() == null) {
            jwtService.parse(header.substring(7).trim())
                    .flatMap(claims -> users.findById(claims.userId())
                            .filter(u -> u.isEnabled() && u.getTokenVersion() == claims.tokenVersion()))
                    .ifPresent(user -> {
                        var principal = new AuthenticatedUser(user.getId(), user.getEmail());
                        var auth = new UsernamePasswordAuthenticationToken(principal, null,
                                List.of(new SimpleGrantedAuthority("ROLE_USER")));
                        SecurityContextHolder.getContext().setAuthentication(auth);
                    });
        }
        chain.doFilter(request, response);
    }
}
