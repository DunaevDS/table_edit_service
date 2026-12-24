package ru.example.table_edit_service.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app")
public record AppProperties(@DefaultValue Cluster cluster, @DefaultValue Security security,
                            @DefaultValue Ws ws, @DefaultValue Events events) {
    public record Cluster(String nodeId, String bus) {}
    public record Security(String issuerUri, boolean embeddedAuthServer, String audience) {}
    public record Ws(List<String> allowedOrigins, int maxTextMessageBytes, int sendTimeLimitMs,
                     int sendBufferBytes, @DefaultValue("256") int maxPendingMessages,
                     @DefaultValue("4194304") int maxSnapshotBytes) {}
    public record Events(int replayLimit, int retentionPerTable) {}
}
