package ru.example.table_edit_service.config;

import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import ru.example.table_edit_service.event.RedisTableEventBus;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.cluster.bus", havingValue = "redis")
public class RedisBusConfig {
    @Bean
    ThreadPoolTaskExecutor redisTableEventsExecutor() {
        var executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(1000);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setDaemon(true);
        executor.setThreadNamePrefix("redis-table-events-");
        executor.setWaitForTasksToCompleteOnShutdown(false);
        return executor;
    }

    @Bean
    RedisMessageListenerContainer tableEventListenerContainer(RedisConnectionFactory connectionFactory,
            @Qualifier("redisTableEventsExecutor") ThreadPoolTaskExecutor executor) {
        var container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.setTaskExecutor(executor);
        return container;
    }

    @Bean
    RedisTableEventBus tableEventBus(AppProperties properties, StringRedisTemplate redis,
                                    RedisMessageListenerContainer container, ObjectMapper json) {
        return new RedisTableEventBus(properties.cluster().nodeId(), redis, container, json);
    }
}
