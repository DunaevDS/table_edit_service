package ru.example.table_edit_service.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.example.table_edit_service.domain.EventEntity;

public interface EventRepository extends JpaRepository<EventEntity, Long> {
    List<EventEntity> findByTableIdAndVersionGreaterThanOrderByVersion(UUID tableId, long version,
                                                                     Pageable pageable);

    @Modifying
    @Query("delete from EventEntity e where e.tableId = :tableId and e.version <= :version")
    int deleteThroughVersion(@Param("tableId") UUID tableId, @Param("version") long version);
}
