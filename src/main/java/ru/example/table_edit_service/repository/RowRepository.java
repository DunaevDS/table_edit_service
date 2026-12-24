package ru.example.table_edit_service.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.example.table_edit_service.domain.RowEntity;

public interface RowRepository extends JpaRepository<RowEntity, UUID> {
    boolean existsByIdAndTableId(UUID id, UUID tableId);
    List<RowEntity> findByTableIdOrderByRowIndex(UUID tableId);
}
