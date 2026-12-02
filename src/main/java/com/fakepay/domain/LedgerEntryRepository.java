package com.fakepay.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long>, JpaSpecificationExecutor<LedgerEntry> {

    /** 새로 만든 성공 보류(재전송 아님)가 둘 이상인 보류 키. 멱등이 지켜지면 항상 비어 있다. */
    @Query("""
            select l.idempotencyKey from LedgerEntry l
            where l.requestType = com.fakepay.domain.OpType.HOLD and l.result = 'SUCCESS' and l.replayed = false
            group by l.idempotencyKey
            having count(l) > 1
            """)
    List<String> findHoldKeysWithMultipleSuccess();

    long countByRequestType(OpType requestType);

    long countByReplayedTrue();

    long countByFaultInjectedTrue();
}
