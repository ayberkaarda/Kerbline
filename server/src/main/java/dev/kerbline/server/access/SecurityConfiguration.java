package dev.kerbline.server.access;

import dev.kerbline.server.access.Role.Right;
import dev.kerbline.server.web.Failures;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Every call needs an API key with the role for what it does. */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiKeys keys, JsonMapper json) throws Exception {
        return http.authorizeHttpRequests(requests -> requests
                        // The server itself ends a stream or reports an error. The request was checked when it came in.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR, DispatcherType.INCLUDE)
                        .permitAll()
                        // On a port of their own that is not published.
                        .requestMatchers(EndpointRequest.toAnyEndpoint())
                        .permitAll()
                        .requestMatchers("/openapi/**", "/docs", "/swagger-ui/**")
                        .permitAll()
                        // The token in the path is the key.
                        .requestMatchers(HttpMethod.GET, "/v1/tracking/*", "/v1/tracking/*/live")
                        .permitAll()
                        .requestMatchers("/v1/me")
                        .authenticated()
                        .requestMatchers("/v1/keys/**")
                        .hasAuthority(Right.KEYS.name())
                        .requestMatchers(HttpMethod.POST, "/v1/orders", "/v1/orders/*/cancel")
                        .hasAuthority(Right.ORDER.name())
                        .requestMatchers(
                                HttpMethod.GET, "/v1/orders/*", "/v1/orders/*/estimate", "/v1/orders/*/tracking")
                        .hasAnyAuthority(Right.READ.name(), Right.ORDER.name())
                        .requestMatchers(
                                HttpMethod.POST,
                                "/v1/positions",
                                "/v1/orders/*/picked-up",
                                "/v1/orders/*/delivered",
                                "/v1/orders/*/give-back",
                                "/v1/offers/*/accept",
                                "/v1/offers/*/reject",
                                "/v1/couriers/*/start-shift",
                                "/v1/couriers/*/end-shift")
                        .hasAuthority(Right.REPORT.name())
                        .requestMatchers(HttpMethod.GET, "/v1/couriers/*", "/v1/offers/*")
                        .hasAnyAuthority(Right.READ.name(), Right.REPORT.name())
                        .requestMatchers(HttpMethod.GET, "/v1/**")
                        .hasAuthority(Right.READ.name())
                        .requestMatchers("/v1/**")
                        .hasAuthority(Right.DISPATCH.name())
                        .anyRequest()
                        .denyAll())
                .addFilterBefore(new KeyFilter(keys, json), AuthorizationFilter.class)
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) -> {
                            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                            Failures.write(
                                    json,
                                    response,
                                    HttpStatus.UNAUTHORIZED,
                                    "unauthenticated",
                                    "A valid API key is required.");
                        })
                        .accessDeniedHandler((request, response, error) -> Failures.write(
                                json, response, HttpStatus.FORBIDDEN, "forbidden", "The API key does not allow this.")))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No cookies are used, so there is nothing that a foreign site could abuse.
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }

    /** Keys are the only way in. Without this bean Spring Boot adds a user with a generated password. */
    @Bean
    AuthenticationManager noOtherWayIn() {
        return authentication -> {
            throw new AuthenticationServiceException("Only API keys are accepted");
        };
    }

    /** Finds out who the key belongs to. A request without a valid key goes on as nobody and is refused later. */
    private static final class KeyFilter extends OncePerRequestFilter {

        private static final String BEARER = "Bearer ";

        private final ApiKeys keys;
        private final JsonMapper json;

        KeyFilter(ApiKeys keys, JsonMapper json) {
            this.keys = keys;
            this.json = json;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith(BEARER)) {
                Optional<Caller> caller;
                try {
                    caller = keys.caller(header.substring(BEARER.length()));
                } catch (DataAccessException | CannotCreateTransactionException e) {
                    logger.warn("Could not look up an API key: " + e.getMessage());
                    Failures.write(
                            json, response, HttpStatus.SERVICE_UNAVAILABLE, "busy", "The key cannot be checked now.");
                    return;
                }
                caller.ifPresent(SecurityConfiguration::remember);
            }
            chain.doFilter(request, response);
        }
    }

    private static void remember(Caller caller) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                caller,
                null,
                caller.role().rights().stream()
                        .map(right -> new SimpleGrantedAuthority(right.name()))
                        .toList()));
        SecurityContextHolder.setContext(context);
    }
}
