package com.fakepay.domain;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PgOperationRepository extends JpaRepository<PgOperation, Long> {

    Optional<PgOperation> findByIdempotencyKey(String idempotencyKey);
}
