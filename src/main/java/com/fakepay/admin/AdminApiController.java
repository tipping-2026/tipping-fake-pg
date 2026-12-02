package com.fakepay.admin;

import com.fakepay.domain.HoldStatus;
import com.fakepay.domain.LedgerEntry;
import com.fakepay.domain.LedgerEntryRepository;
import com.fakepay.domain.OpType;
import com.fakepay.domain.PgHold;
import com.fakepay.domain.PgHoldRepository;
import com.fakepay.fault.FaultConfig;
import com.fakepay.fault.FaultInjectionService;
import com.fakepay.fault.FaultPreset;
import com.fakepay.pg.PgService;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 측정 스크립트·장애 주입용 관리 API(서명 없음, 시연용). 공개 주소에 열어 둘 때는 보안 그룹으로 막는다.
 */
@RestController
@RequestMapping("/pg/admin")
public class AdminApiController {

    private static final int MAX_LIMIT = 10_000;

    private final LedgerEntryRepository ledger;
    private final PgHoldRepository holds;
    private final FaultInjectionService faults;
    private final PgService pg;

    public AdminApiController(LedgerEntryRepository ledger, PgHoldRepository holds, FaultInjectionService faults,
                              PgService pg) {
        this.ledger = ledger;
        this.holds = holds;
        this.faults = faults;
        this.pg = pg;
    }

    // ------------------------------------------------------------ 원장

    /** 요청 원장. 오래된 것부터 id 순. 필터: participationId, idempotencyKey, type, afterId. */
    @GetMapping("/ledger")
    public Map<String, Object> ledger(@RequestParam(required = false) Long participationId,
                                      @RequestParam(required = false) String idempotencyKey,
                                      @RequestParam(required = false) OpType type,
                                      @RequestParam(required = false) Long afterId,
                                      @RequestParam(defaultValue = "1000") int limit) {
        Specification<LedgerEntry> spec = (root, q, cb) -> {
            List<Predicate> ps = new ArrayList<>();
            if (participationId != null) {
                ps.add(cb.equal(root.get("participationId"), participationId));
            }
            if (idempotencyKey != null) {
                ps.add(cb.or(cb.equal(root.get("idempotencyKey"), idempotencyKey),
                        cb.equal(root.get("holdIdempotencyKey"), idempotencyKey)));
            }
            if (type != null) {
                ps.add(cb.equal(root.get("requestType"), type));
            }
            if (afterId != null) {
                ps.add(cb.greaterThan(root.get("id"), afterId));
            }
            return cb.and(ps.toArray(new Predicate[0]));
        };
        int size = Math.max(1, Math.min(limit, MAX_LIMIT));
        List<LedgerView> entries = ledger.findAll(spec, PageRequest.of(0, size, Sort.by("id"))).stream()
                .map(LedgerView::of).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total", ledger.count(spec));
        out.put("returned", entries.size());
        out.put("entries", entries);
        return out;
    }

    /** 이중 결제 0 확인용 요약. 두 위반 목록은 정상이면 비어 있다. */
    @GetMapping("/ledger/summary")
    public Map<String, Object> summary() {
        Map<String, Long> byType = new LinkedHashMap<>();
        for (OpType t : OpType.values()) {
            byType.put(t.name(), ledger.countByRequestType(t));
        }
        Map<String, Long> holdsByStatus = new LinkedHashMap<>();
        for (HoldStatus s : HoldStatus.values()) {
            holdsByStatus.put(s.name(), holds.countByStatusAndTombstoneFalse(s));
        }
        List<String> multiKeys = ledger.findHoldKeysWithMultipleSuccess();
        List<Long> multiParticipations = holds.findParticipationsWithMultipleActiveHolds();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalRequests", ledger.count());
        out.put("byType", byType);
        out.put("replayedCount", ledger.countByReplayedTrue());
        out.put("faultInjectedCount", ledger.countByFaultInjectedTrue());
        out.put("holdsByStatus", holdsByStatus);
        out.put("holdKeysWithMultipleSuccess", Map.of("count", multiKeys.size(), "keys", multiKeys));
        out.put("participationsWithMultipleActiveHolds",
                Map.of("count", multiParticipations.size(), "participationIds", multiParticipations));
        out.put("doubleHoldViolations", multiKeys.size() + multiParticipations.size());
        return out;
    }

    /** 보류 현재 상태(티핑 A-06 대조용). */
    @GetMapping("/holds")
    public List<HoldView> holds(@RequestParam(required = false) Long participationId) {
        List<PgHold> rows = participationId == null ? holds.findAll() : holds.findAll().stream()
                .filter(h -> participationId.equals(h.getParticipationId())).toList();
        return rows.stream().map(HoldView::of).toList();
    }

    /** 원장·멱등 기록·보류를 모두 비운다(측정 사이 초기화). 장애 주입 설정은 그대로. */
    @PostMapping("/reset")
    public Map<String, String> reset() {
        pg.resetLedger();
        return Map.of("status", "RESET");
    }

    // ------------------------------------------------------------ 장애 주입

    @GetMapping("/faults")
    public List<FaultView> faults() {
        return faults.snapshot().entrySet().stream().map(e -> FaultView.of(e.getKey(), e.getValue())).toList();
    }

    /** 한 요청 종류의 설정을 통째로 바꾼다. 빠진 필드는 0/false. */
    @PutMapping("/faults/{type}")
    public FaultView setFault(@PathVariable String type, @RequestBody FaultConfig config) {
        OpType t = parseType(type);
        faults.set(t, config);
        return FaultView.of(t, faults.get(t));
    }

    /** 프리셋(normal | slow | drop | fail30)을 types(쉼표 구분, 생략하면 전부)에 적용. */
    @PostMapping("/faults/preset/{preset}")
    public List<FaultView> preset(@PathVariable String preset, @RequestParam(required = false) String types) {
        faults.applyPreset(parsePreset(preset), parseTypes(types));
        return faults();
    }

    @PostMapping("/faults/reset")
    public List<FaultView> resetFaults() {
        faults.reset();
        return faults();
    }

    static OpType parseType(String s) {
        try {
            return OpType.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("모르는 요청 종류: " + s + " (HOLD|CAPTURE|RELEASE|INQUIRE)");
        }
    }

    static FaultPreset parsePreset(String s) {
        try {
            return FaultPreset.valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("모르는 프리셋: " + s + " (normal|slow|drop|fail30)");
        }
    }

    static List<OpType> parseTypes(String types) {
        if (types == null || types.isBlank()) {
            return Arrays.asList(OpType.values());
        }
        return Arrays.stream(types.split(",")).map(AdminApiController::parseType).toList();
    }

    // ------------------------------------------------------------ 응답 모양

    public record FaultView(String type, double delaySeconds, int failureRatePercent, boolean noResponse,
                            boolean dropBeforeProcessing, String label, String severity) {
        public static FaultView of(OpType type, FaultConfig c) {
            return new FaultView(type.name(), c.delaySeconds(), c.failureRatePercent(), c.noResponse(),
                    c.dropBeforeProcessing(), c.label(), c.severity());
        }
    }

    public record LedgerView(Long id, String requestType, String source, String idempotencyKey,
                             String holdIdempotencyKey, Long participationId, Long amount, String result,
                             String status, String failCode, String pgTxId, boolean replayed,
                             boolean faultInjected, String injectedFault, long injectedDelayMs, long latencyMs,
                             String createdAt) {
        static LedgerView of(LedgerEntry l) {
            return new LedgerView(l.getId(), l.getRequestType().name(), l.getSource(), l.getIdempotencyKey(),
                    l.getHoldIdempotencyKey(), l.getParticipationId(), l.getAmount(), l.getResult(), l.getStatus(),
                    l.getFailCode(), l.getPgTxId(), l.isReplayed(), l.isFaultInjected(), l.getInjectedFault(),
                    l.getInjectedDelayMs(), l.getLatencyMs(), l.getCreatedAt().toString());
        }
    }

    public record HoldView(String holdKey, Long participationId, Long amount, String methodCode, String status,
                           String pgTxId, String failCode, boolean tombstone, int callbackAttempts,
                           boolean callbackDelivered, String createdAt, String updatedAt) {
        static HoldView of(PgHold h) {
            return new HoldView(h.getHoldKey(), h.getParticipationId(), h.getAmount(), h.getMethodCode(),
                    h.getStatus().name(), h.getPgTxId(), h.getFailCode(), h.isTombstone(), h.getCallbackAttempts(),
                    h.getCallbackDeliveredAt() != null, h.getCreatedAt().toString(), h.getUpdatedAt().toString());
        }
    }
}
