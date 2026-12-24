package ru.example.table_edit_service.config;

import java.util.Map;
import org.springframework.boot.web.server.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;
import ru.example.table_edit_service.ws.TableWebSocketHandler;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@EnableScheduling
public class WebSocketConfig implements WebSocketConfigurer {
    private final TableWebSocketHandler handler;
    private final AppProperties.Ws properties;

    public WebSocketConfig(TableWebSocketHandler handler, AppProperties properties) {
        this.handler = handler;
        this.properties = properties.ws();
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(handler, "/ws/tables").setAllowedOrigins(properties.allowedOrigins().toArray(String[]::new))
                .addInterceptors(new ActorHandshakeInterceptor());
    }

    @Bean
    @Lazy
    ServletServerContainerFactoryBean webSocketContainer() {
        var container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(properties.maxTextMessageBytes());
        container.setAsyncSendTimeout((long) properties.sendTimeLimitMs());
        return container;
    }

    @EventListener
    void initializeContainer(ServletWebServerInitializedEvent event) {
        event.getApplicationContext().getBean("webSocketContainer");
    }

    private static final class ActorHandshakeInterceptor implements HandshakeInterceptor {
        @Override
        public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler handler, Map<String, Object> attributes) {
            var principal = request.getPrincipal();
            if (JwtActor.valid(JwtActor.resolve(principal)) && !JwtActor.expired(JwtActor.expiresAt(principal))) {
                return true;
            }
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        }

        @Override
        public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Exception exception) {}
    }
}
