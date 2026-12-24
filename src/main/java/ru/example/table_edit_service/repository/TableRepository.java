package ru.example.table_edit_service.repository;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.example.table_edit_service.domain.TableEntity;

public interface TableRepository extends JpaRepository<TableEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from TableEntity t where t.id = :id")
    Optional<TableEntity> findByIdWithLock(@Param("id") UUID id);

    @Query("select t.version from TableEntity t where t.id = :id")
    Optional<Long> findVersionById(@Param("id") UUID id);
}
