package ru.example.table_edit_service.config;

import java.security.Principal;
import java.time.Instant;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.StringUtils;

/** Извлекает личность и срок доступа из проверенного JWT. */
public final class JwtActor {
    private JwtActor() {}

    public static String resolve(Principal principal) {
        if (principal instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()) {
            Object subject = jwt.getToken().getClaims().get("sub");
            if (subject instanceof String actor && StringUtils.hasText(actor)) {
                return actor;
            }
            Object clientId = jwt.getToken().getClaims().get("client_id");
            if (clientId instanceof String actor && StringUtils.hasText(actor)) {
                return actor;
            }
        }
        return null;
    }

    public static boolean valid(String actor) {
        return StringUtils.hasText(actor) && actor.length() <= 128 && actor.indexOf('\0') < 0;
    }

    public static Instant expiresAt(Principal principal) {
        return principal instanceof JwtAuthenticationToken jwt ? jwt.getToken().getExpiresAt() : null;
    }

    public static boolean expired(Instant expiresAt) {
        return expiresAt != null && !Instant.now().isBefore(expiresAt);
    }
}
