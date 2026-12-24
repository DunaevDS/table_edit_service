package ru.example.table_edit_service.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Локальные RSA-ключи и JwtEncoder/JwtDecoder для тестов. */
@TestConfiguration(proxyBeanMethods = false)
public class TestJwtConfig {
    public static final String ISSUER = "test-issuer";
    public static final String SCOPE = "table.read table.write";

    private static final RSAKey KEY = rsaKey("test-key");
    private static final RSAKey FOREIGN_KEY = rsaKey("foreign-key");
    private static final JwtEncoder ENCODER = encoder(KEY);
    private static final JwtEncoder FOREIGN_ENCODER = encoder(FOREIGN_KEY);

    @Bean
    JwtEncoder jwtEncoder() {
        return ENCODER;
    }

    @Bean
    JwtDecoder jwtDecoder() {
        try {
            return NimbusJwtDecoder.withPublicKey(KEY.toRSAPublicKey()).build();
        } catch (JOSEException e) {
            throw new IllegalStateException("Не удалось получить публичный ключ", e);
        }
    }

    /** Действующий токен актора со scope table.read table.write. */
    public static String token(String actor) {
        return token(ENCODER, actor, Instant.now().plusSeconds(3600));
    }

    /** Просроченный токен. */
    public static String expiredToken(String actor) {
        return token(ENCODER, actor, Instant.now().minusSeconds(600));
    }

    /** Токен, подписанный чужим RSA-ключом. */
    public static String foreignKeyToken(String actor) {
        return token(FOREIGN_ENCODER, actor, Instant.now().plusSeconds(3600));
    }

    private static String token(JwtEncoder encoder, String actor, Instant expiresAt) {
        Instant issuedAt = expiresAt.minusSeconds(3600);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .subject(actor)
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .claim("scope", SCOPE)
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private static JwtEncoder encoder(RSAKey key) {
        JWKSource<SecurityContext> source = new ImmutableJWKSet<>(new JWKSet(key));
        return new NimbusJwtEncoder(source);
    }

    private static RSAKey rsaKey(String keyId) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            return new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                    .privateKey((RSAPrivateKey) pair.getPrivate())
                    .keyID(keyId)
                    .build();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Не удалось создать RSA-ключ", e);
        }
    }
}
