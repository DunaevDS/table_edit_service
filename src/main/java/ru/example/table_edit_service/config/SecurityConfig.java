package ru.example.table_edit_service.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import static org.springframework.security.config.Customizer.withDefaults;

/** Stateless-цепочка API и WS: закрытый по умолчанию доступ и явный Bearer-токен. */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {
    @Bean
    @Order(2)
    SecurityFilterChain resourceServerSecurity(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/api/**", "/ws/**").authenticated()
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/error", "/", "/index.html",
                                "/favicon.ico", "/assets/**", "/css/**", "/js/**").permitAll()
                        .anyRequest().denyAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .oauth2ResourceServer(resource -> resource.bearerTokenResolver(new WsBearerTokenResolver())
                        .jwt(withDefaults()))
                .build();
    }
}
