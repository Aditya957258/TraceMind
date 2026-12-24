package com.tracemind.backend.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

@Configuration
public class SecurityConfig {

    @Bean
    public org.springframework.security.authentication.AuthenticationManager
            authenticationManager() {

        return authentication -> {
            throw new org.springframework.security.authentication
                    .BadCredentialsException(
                            "Use TraceMind account authentication");
        };
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            AccountAuthenticationService accounts)
            throws Exception {

        http
                .addFilterBefore(
                        new ActiveAccountFilter(accounts),
                        org.springframework.security.web.access
                                .intercept.AuthorizationFilter.class)

                .addFilterAfter(
                        new AnalysisRateLimitFilter(),
                        org.springframework.security.web.access
                                .intercept.AuthorizationFilter.class)

                .cors(Customizer.withDefaults())
                .csrf(Customizer.withDefaults())

                .authorizeHttpRequests(auth -> auth

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/health",
                                "/actuator/health"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/auth/csrf"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/auth/register",
                                "/api/v1/auth/login"
                        ).permitAll()

                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/auth/me"
                        ).authenticated()

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/auth/logout",
                                "/api/v1/auth/change-password"
                        ).authenticated()

                        // Notification and activity operations
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/notifications",
                                "/api/v1/notifications/unread-count",
                                "/api/v1/workspaces/*/activity"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/notifications/*/read"
                        ).hasRole("USER")

                        // Workspace operations
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/workspaces",
                                "/api/v1/workspaces/*"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/workspaces",
                                "/api/v1/workspaces/*/rename"
                        ).hasRole("USER")

                        // Workspace collaboration operations
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/workspace-invitations",
                                "/api/v1/workspaces/*/invitations",
                                "/api/v1/workspaces/*/members"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/workspaces/*/invitations",
                                "/api/v1/workspace-invitations/*/accept",
                                "/api/v1/workspace-invitations/*/decline",
                                "/api/v1/workspaces/*/invitations/*/revoke",
                                "/api/v1/workspaces/*/members/*/role"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/workspaces/*/members/*"
                        ).hasRole("USER")

                        // Shared workspace repository operations
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/workspaces/*/projects",
                                "/api/v1/workspaces/*/projects/*"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/workspaces/*/projects"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/workspaces/*/projects/*"
                        ).hasRole("USER")


                        // Workspace-scoped analysis reports
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/workspaces/*/reports",
                                "/api/v1/workspaces/*/reports/*"
                        ).hasRole("USER")
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/workspaces/*/projects/*/reports/pull-request",
                                "/api/v1/workspaces/*/reports/compare"
                        ).hasRole("USER")

                        // Owner-scoped project operations
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/projects",
                                "/api/v1/projects/*/connection-status"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/projects"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.DELETE,
                                "/api/v1/projects/*"
                        ).hasRole("USER")

                        // Public repository analysis tools
                        .requestMatchers(
                                HttpMethod.GET,
                                "/api/v1/analysis/*/*",
                                "/api/v1/structure/*/*",
                                "/api/v1/dependencies/*/*",
                                "/api/v1/code-analysis/*/*",
                                "/api/v1/change-risk/*/*",
                                "/api/v1/repository-intelligence/*/*",
                                "/api/v1/pull-request-intelligence/*/*/*"
                        ).hasRole("USER")

                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/report-exports/pull-request"
                        ).hasRole("USER")

                        .anyRequest().denyAll()
                )

                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .requestCache(cache -> cache.disable())

                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(
                                new HttpStatusEntryPoint(
                                        HttpStatus.UNAUTHORIZED))
                        .accessDeniedHandler(
                                (request, response, exception) -> {
                                    response.setStatus(403);
                                    response.setContentType(
                                            "application/json");
                                    response.setHeader(
                                            "Cache-Control", "no-store");
                                    response.getWriter().write(
                                            "{\"status\":403,"
                                            + "\"message\":"
                                            + "\"Access denied or invalid CSRF token\"}");
                                }));

        return http.build();
    }
}
