package ru.example.table_edit_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static ru.example.table_edit_service.support.JsonSupport.number;
import static ru.example.table_edit_service.support.JsonSupport.strings;
import static ru.example.table_edit_service.support.JsonSupport.text;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import ru.example.table_edit_service.support.RestTestSupport;
import ru.example.table_edit_service.support.TestJwtConfig;
import ru.example.table_edit_service.support.WsTestClient;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestJwtConfig.class)
class SecurityIntegrationTest extends AbstractIntegrationTest {

    @Test
    void restRejectsMissingExpiredAndForeignTokens() {
        assertThat(rest.me(null).status()).isEqualTo(401);
        assertThat(rest.get("/api/tables/00000000-0000-0000-0000-000000000000", null).status())
                .isEqualTo(401);
        assertThat(rest.post("/api/tables", null, Map.of("name", "x", "rows", 1, "columns", new String[]{"c1"}))
                .status()).isEqualTo(401);
        assertThat(rest.me(TestJwtConfig.expiredToken("alice")).status()).isEqualTo(401);
        assertThat(rest.me(TestJwtConfig.foreignKeyToken("alice")).status()).isEqualTo(401);
        assertThat(rest.me(TestJwtConfig.token("alice")).status()).isEqualTo(200);
    }

    @Test
    void wsHandshakeRejectedWithoutValidToken() {
        assertThatThrownBy(() -> WsTestClient.connect(json, wsUrl(null)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Не удалось подключиться");
        assertThatThrownBy(() -> WsTestClient.connect(json, wsUrl(TestJwtConfig.expiredToken("alice"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Не удалось подключиться");
        assertThatThrownBy(() -> WsTestClient.connect(json, wsUrl(TestJwtConfig.foreignKeyToken("alice"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Не удалось подключиться");
    }

    @Test
    void meReturnsSubjectAndScopesFromToken() {
        RestTestSupport.Response response = rest.me(TestJwtConfig.token("alice"));
        assertThat(response.status()).isEqualTo(200);
        assertThat(text(response.body(), "subject")).isEqualTo("alice");
        assertThat(strings(response.body().get("scopes"))).containsExactly("table.read", "table.write");
    }

    @Test
    void actorCannotBeForgedThroughEditPayload() {
        TableRef table = createTable();
        WsTestClient alice = connect("alice");
        subscribe(alice, table.tableId());

        Map<String, Object> edit = editMessage(table.tableId(), table.rowId(), "c1", "spoofed", 0, 1000);
        edit.put("actor", "mallory");
        alice.send(edit);

        JsonNode result = alice.awaitMessage(resultFor(editIdOf(edit)), TIMEOUT);
        assertThat(result.get("applied").booleanValue()).isTrue();
        assertThat(text(result.get("cell"), "editActor")).isEqualTo("alice");
        assertThat(number(result, "version")).isEqualTo(1);

        JsonNode snapshot = rest.snapshot(TestJwtConfig.token("owner"), table.tableId().toString());
        JsonNode cell = findCell(snapshot, table.rowId(), "c1");
        assertThat(text(cell, "editActor")).isEqualTo("alice");
        assertThat(text(cell, "value")).isEqualTo("spoofed");

        JsonNode update = alice.awaitMessage(updateWith(1, "spoofed"), TIMEOUT);
        assertThat(text(update, "actor")).isEqualTo("alice");
        assertThat(text(update.get("cell"), "editActor")).isEqualTo("alice");
    }
}
