package com.foodorder.common.security;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import tools.jackson.databind.ObjectMapper;

@Configuration
class BootstrapSecurityConfig {
    @Bean
    SecurityFilterChain bootstrapSecurityFilterChain(HttpSecurity http, ObjectMapper mapper,
            @Value("${foodorder.security.allowed-origins}") String configuredOrigins, SessionAuthentication sessionAuthentication) throws Exception {
        Set<String> origins = Arrays.stream(configuredOrigins.split(","))
                .map(String::strip).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
        if (origins.isEmpty()) {
            throw new IllegalStateException("Auth origin allowlist must not be empty");
        }
        ApiSecurityErrors errors = new ApiSecurityErrors(mapper);
        HttpSessionCsrfTokenRepository csrfRepository = new HttpSessionCsrfTokenRepository();
        csrfRepository.setHeaderName("X-CSRF-Token");

        // Only implemented endpoints are exposed.
        // HttpSession is for CSRF state only; it must never carry authentication.
        return http
                .securityContext(context -> context.securityContextRepository(new NullSecurityContextRepository()))
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(csrf -> csrf.csrfTokenRepository(csrfRepository)
                        // A07 has only explicit Bearer authentication, never cookie/session authentication.
                        // Cookie-backed auth POST endpoints remain CSRF/Origin protected.
                        .ignoringRequestMatchers(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.PATCH, "/api/users/me"))
                        .csrfTokenRequestHandler(new XorCsrfTokenRequestAttributeHandler()))
                .addFilterBefore(new AuthOriginFilter(origins, errors), CsrfFilter.class)
                .exceptionHandling(exceptions -> exceptions
                        .accessDeniedHandler((request, response, exception) -> errors.denied(response, exception))
                        .authenticationEntryPoint((request, response, exception) -> {
                            if (request.getRequestURI().equals(request.getContextPath() + "/api/users/me")) {
                                errors.unauthenticated(response, exception);
                            } else {
                                errors.denied(response, false);
                            }
                        }))
                .oauth2ResourceServer(resource -> resource
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(sessionAuthentication))
                        .authenticationEntryPoint((request, response, exception) -> errors.unauthenticated(response, exception)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/auth/signup", "/api/auth/login", "/api/auth/refresh", "/api/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/users/me").authenticated()
                        .requestMatchers(HttpMethod.PATCH, "/api/users/me").hasRole("CUSTOMER")
                        .anyRequest().denyAll())
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .build();
    }

    @Bean
    UserDetailsService noBootstrapUser() {
        return username -> { throw new UsernameNotFoundException("No bootstrap accounts"); };
    }
}
