package ru.example.table_edit_service.config;

import jakarta.servlet.http.HttpServletRequest;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.BearerTokenErrors;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/** Извлекает Bearer-токен из заголовка Authorization или query-параметра access_token. */
public final class WsBearerTokenResolver implements BearerTokenResolver {
    private static final RequestMatcher WS = PathPatternRequestMatcher.withDefaults().matcher("/ws/**");
    private static final Pattern BEARER = Pattern.compile("[a-zA-Z0-9._~+/-]+=*");
    private final DefaultBearerTokenResolver headerResolver = new DefaultBearerTokenResolver();

    @Override
    public String resolve(HttpServletRequest request) {
        String header = headerResolver.resolve(request);
        if (!"GET".equals(request.getMethod()) || !WS.matches(request)) {
            return header;
        }
        String[] tokens = request.getParameterValues("access_token");
        if (tokens == null) {
            return header;
        }
        if (header != null || tokens.length != 1 || !BEARER.matcher(tokens[0]).matches()) {
            throw new OAuth2AuthenticationException(BearerTokenErrors.invalidRequest("Invalid bearer token parameters"));
        }
        return tokens[0];
    }
}
