package com.fakepay.domain;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PgHoldRepository extends JpaRepository<PgHold, Long> {

    Optional<PgHold> findByHoldKey(String holdKey);

    long countByStatusAndTombstoneFalse(HoldStatus status);

    /** 같은 참여에 HELD/CAPTURED 보류가 서로 다른 키로 둘 이상인 참여 ID (이중 결제 의심). */
    @Query("""
            select h.participationId from PgHold h
            where h.tombstone = false
              and h.status in (com.fakepay.domain.HoldStatus.HELD, com.fakepay.domain.HoldStatus.CAPTURED)
              and h.participationId is not null
            group by h.participationId
            having count(h) > 1
            """)
    List<Long> findParticipationsWithMultipleActiveHolds();
}
