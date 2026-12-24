package ru.example.table_edit_service.api;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.example.table_edit_service.api.dto.CreateTableRequest;
import ru.example.table_edit_service.api.dto.MeResponse;
import ru.example.table_edit_service.config.AppProperties;
import ru.example.table_edit_service.config.JwtActor;
import ru.example.table_edit_service.model.TableSnapshot;
import ru.example.table_edit_service.service.TableEditService;

@RestController
@RequestMapping("/api")
public class TableController {
    private final TableEditService edits;
    private final AppProperties properties;

    public TableController(TableEditService edits, AppProperties properties) {
        this.edits = edits;
        this.properties = properties;
    }

    @PostMapping("/tables")
    public ResponseEntity<TableSnapshot> create(@Valid @RequestBody CreateTableRequest request) {
        TableSnapshot snapshot = edits.createTable(request.name(), request.rows(), request.columns());
        return ResponseEntity.created(URI.create("/api/tables/" + snapshot.tableId())).body(snapshot);
    }

    @GetMapping("/tables/{id}")
    public TableSnapshot get(@PathVariable UUID id) {
        return edits.snapshot(id, null, 0);
    }

    @GetMapping("/tables/{id}/snapshot")
    public TableSnapshot snapshot(@PathVariable UUID id, @RequestParam(required = false) Long sinceVersion) {
        return edits.snapshot(id, sinceVersion, properties.events().replayLimit());
    }

    @GetMapping("/me")
    public MeResponse me(JwtAuthenticationToken jwt) {
        var scopes = jwt.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("SCOPE_")).map(authority -> authority.substring(6))
                .distinct().sorted().toList();
        return new MeResponse(JwtActor.resolve(jwt), scopes);
    }
}
