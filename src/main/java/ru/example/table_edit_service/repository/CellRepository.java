package ru.example.table_edit_service.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.example.table_edit_service.domain.CellEntity;

public interface CellRepository extends JpaRepository<CellEntity, UUID> {
    Optional<CellEntity> findByRowIdAndColKey(UUID rowId, String colKey);

    @Query("""
            select c from CellEntity c, RowEntity r
            where c.rowId = r.id and r.tableId = :tableId
            order by r.rowIndex, c.colKey
            """)
    List<CellEntity> findByTableId(@Param("tableId") UUID tableId);
}
