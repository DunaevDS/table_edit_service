package ru.example.table_edit_service.config;

import java.util.Collection;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.SupplierJwtDecoder;
import org.springframework.util.StringUtils;

/** Настраивает декодер и правила валидации JWT. */
@Configuration(proxyBeanMethods = false)
public class JwtConfig {
    @Bean
    @ConditionalOnMissingBean(JwtDecoder.class)
    @Conditional(UseExternalIssuer.class)
    JwtDecoder issuerJwtDecoder(AppProperties properties) {
        return new SupplierJwtDecoder(() -> {
            var security = properties.security();
            var decoder = NimbusJwtDecoder.withIssuerLocation(security.issuerUri()).build();
            decoder.setJwtValidator(validators(security.issuerUri(), security.audience()));
            return decoder;
        });
    }

    static OAuth2TokenValidator<Jwt> validators(String issuer, String audience) {
        var defaults = StringUtils.hasText(issuer) ? JwtValidators.createDefaultWithIssuer(issuer)
                : JwtValidators.createDefault();
        OAuth2TokenValidator<Jwt> expirationRequired = jwt -> jwt.getExpiresAt() != null
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(
                        new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Missing exp claim", null));
        if (!StringUtils.hasText(audience)) {
            return new DelegatingOAuth2TokenValidator<>(expirationRequired, defaults);
        }
        OAuth2TokenValidator<Jwt> audienceValidator = jwt -> {
            Object claim = jwt.getClaims().get("aud");
            if (audience.equals(claim) || (claim instanceof Collection<?> values && values.contains(audience))) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Invalid token audience", null));
        };
        return new DelegatingOAuth2TokenValidator<>(expirationRequired, defaults, audienceValidator);
    }

    static class UseExternalIssuer implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            var environment = context.getEnvironment();
            boolean embedded = environment.matchesProfiles("dev")
                    && "true".equalsIgnoreCase(environment.getProperty("app.security.embedded-auth-server"));
            return !embedded && StringUtils.hasText(environment.getProperty("app.security.issuer-uri"));
        }
    }
}
