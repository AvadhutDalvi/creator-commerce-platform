
package com.creatorcommerce.platform.identity.security;

import com.creatorcommerce.platform.identity.entity.UserRole;

import io.jsonwebtoken.Claims;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        final String authHeader = request.getHeader("Authorization");

        // Continue if the Authorization header is missing
        // or does not contain a Bearer token.
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        final String jwt = authHeader.substring(7);

        try {
            // Parse and verify the JWT.
            // This also checks the signature and expiration.
            Claims claims = jwtService.extractAllClaims(jwt);

            // Authenticate only if the current request
            // does not already have authentication.
            if (SecurityContextHolder.getContext().getAuthentication() == null) {

                String userId = claims.get("userId", String.class);
                String role = claims.get("role", String.class);

                if (userId == null || role == null) {
                    throw new IllegalArgumentException(
                            "Required JWT claims are missing"
                    );
                }

                // Validate the UUID and role format.
                UUID.fromString(userId);
                UserRole userRole = UserRole.valueOf(role);

                var authorities = List.of(
                        new SimpleGrantedAuthority(
                                "ROLE_" + userRole.name()
                        )
                );

                // User ID becomes the authenticated principal.
                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                userId,
                                null,
                                authorities
                        );

                authentication.setDetails(
                        new WebAuthenticationDetailsSource()
                                .buildDetails(request)
                );

                SecurityContextHolder.getContext()
                        .setAuthentication(authentication);
            }

        } catch (io.jsonwebtoken.JwtException |
                 IllegalArgumentException ex) {

            // Invalid, expired or malformed token.
            SecurityContextHolder.clearContext();
        }

        filterChain.doFilter(request, response);
    }
}
