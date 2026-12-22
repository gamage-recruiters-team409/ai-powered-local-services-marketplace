package com.gamagerecruiters.marketplace.config;

import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    /**
     * CENTRAL LIST OF PUBLIC ENDPOINTS.
     * Team members: Request additions to public endpoints here via reviewed Pull Request.
     */
    public static final String[] PUBLIC_ENDPOINTS = {
            "/api/health",
            ApiPaths.API_V1 + "/auth/register",
            ApiPaths.API_V1 + "/auth/login",
            ApiPaths.API_V1 + "/auth/google",
            ApiPaths.API_V1 + "/auth/refresh",
            ApiPaths.API_V1 + "/auth/verify-email",
            ApiPaths.API_V1 + "/auth/resend-verification",
            ApiPaths.API_V1 + "/auth/forgot-password",
            ApiPaths.API_V1 + "/auth/reset-password",
            // Stripe authenticates webhook requests using its signed payload.
            ApiPaths.API_V1 + "/payments/stripe/webhook",
            ApiPaths.API_V1 + "/categories/**"
    };

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint;
    private final CustomAccessDeniedHandler customAccessDeniedHandler;
    private final List<String> allowedOrigins;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint,
            CustomAccessDeniedHandler customAccessDeniedHandler,
            @Value("${app.auth.cors.allowed-origins:http://localhost:5173}") String allowedOriginsStr
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.jwtAuthenticationEntryPoint = jwtAuthenticationEntryPoint;
        this.customAccessDeniedHandler = customAccessDeniedHandler;
        this.allowedOrigins = Arrays.stream(allowedOriginsStr.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(jwtAuthenticationEntryPoint)
                        .accessDeniedHandler(customAccessDeniedHandler)
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(PUBLIC_ENDPOINTS).permitAll()
                        .requestMatchers(HttpMethod.POST, ApiPaths.API_V1 + "/search/semantic").permitAll()
                        .requestMatchers(HttpMethod.POST, ApiPaths.API_V1 + "/search/comparison-summary").permitAll()
                        .requestMatchers(HttpMethod.POST, ApiPaths.API_V1 + "/search/ai-match-click").permitAll()
                        .requestMatchers(HttpMethod.GET, ApiPaths.API_V1 + "/providers/me").authenticated()
                        .requestMatchers(
                                HttpMethod.GET,
                                ApiPaths.API_V1 + "/search",
                                ApiPaths.API_V1 + "/providers/*"
                        ).permitAll()
                        // Protect provider-scoped listing routes before the public GET /listings/* rule.
                        .requestMatchers(
                                HttpMethod.GET,
                                ApiPaths.API_V1 + "/listings/me",
                                ApiPaths.API_V1 + "/listings/me/summary"
                        ).authenticated()
                        .requestMatchers(
                                HttpMethod.GET,
                                ApiPaths.API_V1 + "/listings/locations/districts",
                                ApiPaths.API_V1 + "/listings/*"
                        ).permitAll()
                        .requestMatchers(HttpMethod.GET, "/ws").permitAll()
                        // Booking calendar feed: calendar apps cannot log in; the secret in the link is the key.
                        .requestMatchers(HttpMethod.GET, ApiPaths.API_V1 + "/calendar/feed/*").permitAll()
                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Requested-With", "Accept"));
        configuration.setExposedHeaders(List.of(
                "Authorization",
                "Content-Disposition",
                "X-Export-Rows",
                "X-Export-Truncated",
                "X-Export-Source-Limited"
        ));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
