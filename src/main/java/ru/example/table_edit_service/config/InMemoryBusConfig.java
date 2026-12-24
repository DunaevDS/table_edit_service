package ru.example.table_edit_service.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.example.table_edit_service.event.InMemoryBroker;
import ru.example.table_edit_service.event.InMemoryTableEventBus;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.cluster.bus", havingValue = "inmemory")
public class InMemoryBusConfig {
    private static final InMemoryBroker BROKER = new InMemoryBroker();

    @Bean
    InMemoryBroker inMemoryBroker() { return BROKER; }

    @Bean
    InMemoryTableEventBus tableEventBus(AppProperties properties, InMemoryBroker broker) {
        return new InMemoryTableEventBus(properties.cluster().nodeId(), broker);
    }
}
