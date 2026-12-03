package com.dsports.security;

import com.dsports.exception.ApiErrors;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Configuration
@EnableWebFluxSecurity
@EnableReactiveMethodSecurity
public class SecurityConfig {

    private final JwtWebFilter jwtWebFilter;
    private final ObjectMapper objectMapper;

    public SecurityConfig(JwtWebFilter jwtWebFilter, ObjectMapper objectMapper) {
        this.jwtWebFilter = jwtWebFilter;
        this.objectMapper = objectMapper;
    }

    @Bean
    public SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers("/favicon.ico").permitAll()
                        .pathMatchers("/api/auth/register", "/api/auth/login", "/api/auth/refresh").permitAll()
                        .pathMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .pathMatchers("/actuator/**").hasRole("ADMIN")
                        .pathMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**", "/api-docs/**").permitAll()
                        .pathMatchers("/api-docs/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/catalog/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/media/*", "/api/media/*/*").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/prices/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/inventory/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/reviews/product/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/venues", "/api/v1/venues/**").permitAll()
                        // Cricket: the only public routes (a started match's scorecard and its analytics, a player's career statistics, and the live list). Anything else under /api/v1/matches (setup, scoring, "my matches") needs a sign-in.
                        .pathMatchers(HttpMethod.GET, "/api/v1/matches/*/scorecard", "/api/v1/matches/*/analytics", "/api/v1/matches/*/summary-facts", "/api/v1/players/*/stats").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/public/matches/live", "/api/v1/public/players").permitAll()
                        // The public key set for verifying access tokens (empty in HS256 mode).
                        .pathMatchers(HttpMethod.GET, "/.well-known/jwks.json").permitAll()
                        // Razorpay calls this without a sign-in; it is verified by its signature header inside the controller (the route exists only when payment.gateway=razorpay).
                        .pathMatchers(HttpMethod.POST, "/api/v1/payments/razorpay/webhook").permitAll()
                        // Community: browsing open "Looking for" posts is public; posting, responding, reporting, following and the feed need a sign-in (the catch-all below).
                        .pathMatchers(HttpMethod.GET, "/api/v1/community/posts").permitAll()
                        // Tournaments: reading a tournament, its fixtures, table, leaderboards and awards is public (names and figures only). "My tournaments" and every change need a sign-in.
                        .pathMatchers(HttpMethod.GET, "/api/v1/tournaments/mine").authenticated()
                        .pathMatchers(HttpMethod.GET, "/api/v1/tournaments", "/api/v1/tournaments/*", "/api/v1/tournaments/*/fixtures", "/api/v1/tournaments/*/table", "/api/v1/tournaments/*/leaderboards", "/api/v1/tournaments/*/awards").permitAll()
                        .pathMatchers("/api/v1/owner/**").hasRole("GROUND_OWNER")
                        // Catalog managers: products (any method) and a read-only view of sports, categories and brands for the dropdowns. Creating or archiving a sport, category or brand, and everything else under /api/admin, stays ADMIN only.
                        .pathMatchers("/api/admin/catalog/products", "/api/admin/catalog/products/**").hasAnyRole("ADMIN", "CATALOG_MANAGER")
                        .pathMatchers(HttpMethod.GET, "/api/admin/catalog/sports", "/api/admin/catalog/categories", "/api/admin/catalog/brands").hasAnyRole("ADMIN", "CATALOG_MANAGER")
                        .pathMatchers("/api/admin/**", "/api/v1/admin/**").hasRole("ADMIN")
                        .pathMatchers("/api/v1/support/staff/**").hasAnyRole("SUPPORT_EXECUTIVE", "ADMIN")
                        .anyExchange().authenticated()
                )
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((exchange, ex) -> writeError(exchange, HttpStatus.UNAUTHORIZED,
                                "AUTHENTICATION_REQUIRED", "Authentication required"))
                        .accessDeniedHandler((exchange, ex) -> writeError(exchange, HttpStatus.FORBIDDEN,
                                "ACCESS_DENIED", "Access denied"))
                )
                .addFilterBefore(jwtWebFilter, SecurityWebFiltersOrder.AUTHENTICATION)
                .build();
    }

    private Mono<Void> writeError(ServerWebExchange exchange, HttpStatus status, String code, String message) {
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(ApiErrors.of(status, code, message, exchange));
        } catch (JsonProcessingException e) {
            return Mono.error(e);
        }
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
    }
}
