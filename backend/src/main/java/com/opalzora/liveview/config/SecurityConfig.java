package com.opalzora.liveview.config;

import com.opalzora.liveview.camera.gateway.GatewayAgentService;
import com.opalzora.liveview.camera.gateway.GatewayAuthFilter;
import com.opalzora.liveview.camera.media.MediaProperties;
import com.opalzora.liveview.security.AccountSetupSessions;
import com.opalzora.liveview.security.CookieJwtAuthenticationFilter;
import com.opalzora.liveview.security.PasswordChangeRequiredFilter;
import com.opalzora.liveview.security.ProfileJwtConverter;
import com.opalzora.liveview.security.SecurityErrorWriter;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class SecurityConfig {

    static final String SUPABASE_AUDIENCE = "authenticated";

    @Bean
    SecurityFilterChain apiSecurity(
            HttpSecurity http,
            JwtDecoder jwtDecoder,
            ProfileJwtConverter profileConverter,
            AccountSetupSessions setupSessions,
            SecurityErrorWriter errors,
            AppProperties props,
            GatewayAgentService gatewayAgents,
            MediaProperties media) throws Exception {
        CorsConfigurationSource cors = corsConfigurationSource(props);

        // CSRF: double-submit cookie for the SPA. XSRF-TOKEN is readable by the app's JavaScript (same origin
        // only) and must be echoed in X-XSRF-TOKEN on every state-changing request.
        CookieCsrfTokenRepository csrfRepo = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepo.setCookieCustomizer(c -> c.secure(props.cookies().secure()).sameSite("Strict").path("/"));

        http
                // No session authentication strategy: Spring's default one (CsrfAuthenticationStrategy) replaces the CSRF token on
                // EVERY authenticated request in a stateless setup like this one, because no request ever finds an authentication
                // already stored. Two overlapping requests then raced (header from the old cookie, cookie already replaced) and the
                // second write failed with CSRF_INVALID. There is no server session to fixate here and sign-in is not done by a
                // Spring authentication filter, so the token stays the same for the whole browser session; the CSRF check itself
                // (header must equal cookie) is unchanged.
                .csrf(csrf -> csrf.spa().csrfTokenRepository(csrfRepo)
                        .sessionAuthenticationStrategy((authentication, request, response) -> { })
                        // Machine endpoints carry no cookie, so CSRF does not apply; each has its own authentication (see below).
                        .ignoringRequestMatchers("/internal/mediamtx/auth", "/api/gateway/**"))
                .cors(c -> c.configurationSource(cors))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                // Cookie token authentication (see CookieJwtAuthenticationFilter for why this is not oauth2ResourceServer()).
                .addFilterBefore(new CookieJwtAuthenticationFilter(jwtDecoder, profileConverter, setupSessions, errors),
                        AnonymousAuthenticationFilter.class)
                // Site gateways: bearer agent token, /api/gateway/** only, grants ROLE_GATEWAY and nothing else.
                .addFilterBefore(new GatewayAuthFilter(gatewayAgents, media), CookieJwtAuthenticationFilter.class)
                .exceptionHandling(e -> e.authenticationEntryPoint(errors).accessDeniedHandler(errors))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/error").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/refresh", "/api/auth/logout").permitAll()
                        // MediaMTX's authentication webhook: checks the caller's address and a secret itself (MediaAuthController).
                        .requestMatchers(HttpMethod.POST, "/internal/mediamtx/auth").permitAll()
                        .requestMatchers("/api/gateway/**").hasRole("GATEWAY")
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .headers(h -> h
                        .contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)))
                .addFilterAfter(new PasswordChangeRequiredFilter(errors), AuthorizationFilter.class);
        return http.build();
    }

    /** Verifies Supabase access tokens: signature, issuer, audience, expiry (30 s leeway), role and subject. */
    @Bean
    JwtDecoder jwtDecoder(AppProperties props) {
        AppProperties.Supabase s = props.supabase();
        String issuer = s.authBaseUrl();
        NimbusJwtDecoder decoder = switch (s.jwtVerification()) {
            case JWKS -> NimbusJwtDecoder.withJwkSetUri(issuer + "/.well-known/jwks.json")
                    .jwsAlgorithms(algs -> {
                        algs.add(SignatureAlgorithm.ES256);
                        algs.add(SignatureAlgorithm.RS256);
                    })
                    .build();
            case LEGACY_HS256 -> NimbusJwtDecoder
                    .withSecretKey(new SecretKeySpec(s.legacyJwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
                    .macAlgorithm(MacAlgorithm.HS256)
                    .build();
        };
        decoder.setJwtValidator(validators(issuer));
        return decoder;
    }

    static OAuth2TokenValidator<Jwt> validators(String issuer) {
        return new DelegatingOAuth2TokenValidator<>(List.of(
                new JwtTimestampValidator(Duration.ofSeconds(30)),
                new JwtIssuerValidator(issuer),
                new JwtClaimValidator<Object>("aud", SecurityConfig::hasAudience),
                new JwtClaimValidator<Object>("role", SUPABASE_AUDIENCE::equals),
                new JwtClaimValidator<Object>("sub", Objects::nonNull),
                new JwtClaimValidator<Object>("exp", Objects::nonNull)));
    }

    private static boolean hasAudience(Object aud) {
        if (aud instanceof String str) return SUPABASE_AUDIENCE.equals(str);
        if (aud instanceof Collection<?> c) return c.contains(SUPABASE_AUDIENCE);
        return false;
    }

    /**
     * Cross-origin access is off unless origins are listed explicitly (recommended deployment serves /api
     * from the same origin as the app, so no CORS is needed). Listed origins may send credentials.
     */
    static CorsConfigurationSource corsConfigurationSource(AppProperties props) {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(props.cors().allowedOriginsOrEmpty());
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
        cfg.setAllowedHeaders(List.of("Content-Type", "X-XSRF-TOKEN", "X-Request-Id"));
        cfg.setExposedHeaders(List.of("X-Request-Id", "Retry-After"));
        cfg.setAllowCredentials(true);
        cfg.setMaxAge(Duration.ofMinutes(10));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cfg);
        return source;
    }
}
