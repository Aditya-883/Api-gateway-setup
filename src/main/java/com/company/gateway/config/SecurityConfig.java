package com.company.gateway.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.ReactiveAuthenticationManager;
import org.springframework.security.authentication.ReactiveAuthenticationManagerResolver;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtReactiveAuthenticationManager;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    private final GatewaySecurityProperties props;

    public SecurityConfig(GatewaySecurityProperties props) {
        this.props = props;
    }

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        ReactiveAuthenticationManager keycloakManager =
                new JwtReactiveAuthenticationManager(keycloakJwtDecoder());
        ReactiveAuthenticationManager springBootManager =
                new JwtReactiveAuthenticationManager(springBootJwtDecoder());

        ReactiveAuthenticationManagerResolver<ServerWebExchange> resolver = exchange -> {
            String path = exchange.getRequest().getPath().value();
            // Liferay routes & Spring Boot initial token-exchange require a Keycloak JWT
            if (path.startsWith("/o/") || path.equals(props.getSpringAuthTokenPath())) {
                return Mono.just(keycloakManager);
            }
            // All other /api/** routes require Spring Boot's 30-min auth_token
            return Mono.just(springBootManager);
        };

        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .cors(Customizer.withDefaults())
                .authorizeExchange(ex -> ex
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers("/actuator/health", "/actuator/info", "/fallback/**").permitAll()
                        .pathMatchers(props.getSpringAuthRefreshPath()).permitAll()
                        .pathMatchers("/o/c/**", "/o/headless-delivery/**", "/api/**").authenticated()
                        .anyExchange().denyAll()
                )
                .oauth2ResourceServer(oauth2 -> oauth2.authenticationManagerResolver(resolver))
                .build();
    }

    private ReactiveJwtDecoder keycloakJwtDecoder() {
        NimbusReactiveJwtDecoder decoder =
                NimbusReactiveJwtDecoder.withJwkSetUri(props.getKeycloakJwkSetUri()).build();

        OAuth2TokenValidator<Jwt> issuerAndTime =
                JwtValidators.createDefaultWithIssuer(props.getKeycloakExpectedIssuer());

        OAuth2TokenValidator<Jwt> clientAndAudience = jwt -> {
            String azp = jwt.getClaimAsString("azp");
            List<String> allowed = props.getKeycloakAllowedClients();
            if (allowed != null && !allowed.isEmpty() && (azp == null || !allowed.contains(azp))) {
                return OAuth2TokenValidatorResult.failure(
                        new OAuth2Error("invalid_token", "Untrusted client (azp): " + azp, null));
            }
            String expectedAud = props.getKeycloakExpectedAudience();
            if (expectedAud != null && !expectedAud.isBlank()) {
                List<String> aud = jwt.getAudience();
                if (aud == null || !aud.contains(expectedAud)) {
                    return OAuth2TokenValidatorResult.failure(
                            new OAuth2Error("invalid_token", "Missing required audience: " + expectedAud, null));
                }
            }
            return OAuth2TokenValidatorResult.success();
        };

        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(issuerAndTime, clientAndAudience));
        return decoder;
    }

    private ReactiveJwtDecoder springBootJwtDecoder() {
        if ("JWKS".equalsIgnoreCase(props.getSpringJwtMode())
                && props.getSpringJwtJwksUri() != null
                && !props.getSpringJwtJwksUri().isBlank()) {
            return NimbusReactiveJwtDecoder.withJwkSetUri(props.getSpringJwtJwksUri()).build();
        }
        SecretKeySpec secretKey = new SecretKeySpec(
                props.getSpringJwtSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        return NimbusReactiveJwtDecoder.withSecretKey(secretKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of("https://app.react.local.com", "http://localhost:5173"));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setExposedHeaders(List.of("X-Correlation-Id"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
