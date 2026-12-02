package com.fakepay.pg;

import com.fakepay.domain.HoldStatus;
import com.fakepay.domain.LedgerEntry;
import com.fakepay.domain.LedgerEntryRepository;
import com.fakepay.domain.OpType;
import com.fakepay.domain.PgHold;
import com.fakepay.domain.PgHoldRepository;
import com.fakepay.domain.PgOperation;
import com.fakepay.domain.PgOperationRepository;
import com.fakepay.fault.InjectionPlan;
import com.fakepay.pg.PgCommands.CaptureCommand;
import com.fakepay.pg.PgCommands.HoldCommand;
import com.fakepay.pg.PgCommands.ReleaseCommand;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보류·확정·해제·조회의 원장 처리. 멱등 키마다 첫 결과를 저장해 두고 같은 키는 그 결과를 돌려준다.
 * 같은 보류 키를 건드리는 요청은 키별 락으로 한 줄로 세워서, 동시 요청에도 보류가 두 개 생기지 않는다.
 * 지연·끊김 같은 응답 장애는 여기서 적용하지 않는다(호출한 쪽이 처리 뒤에 적용).
 */
@Service
public class PgService {

    private static final String OK = "SUCCESS";
    private static final String FAIL = "FAIL";
    private static final String UNKNOWN = "UNKNOWN";

    private final PgHoldRepository holds;
    private final PgOperationRepository ops;
    private final LedgerEntryRepository ledger;
    private final TransactionTemplate tx;
    private final ReentrantLock[] locks = new ReentrantLock[256];

    public PgService(PgHoldRepository holds, PgOperationRepository ops, LedgerEntryRepository ledger,
                     TransactionTemplate tx) {
        this.holds = holds;
        this.ops = ops;
        this.ledger = ledger;
        this.tx = tx;
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    // ---------------------------------------------------------------- 보류

    public PgOutcome hold(HoldCommand c, InjectionPlan plan, String source) {
        return locked(c.idempotencyKey(), () -> doHold(c, plan, source));
    }

    /** 결제창 재진입용: 이 키의 보류 결과가 이미 있으면(재전송) 그것을, 없으면 empty. 새 보류는 만들지 않는다. */
    public Optional<PgOutcome> replayHold(HoldCommand c, String source) {
        PgOutcome out = locked(c.idempotencyKey(), () -> {
            long t0 = System.nanoTime();
            PgOperation ex = ops.findByIdempotencyKey(c.idempotencyKey()).orElse(null);
            return ex == null ? null
                    : replayOrConflict(ex, OpType.HOLD, c.fingerprint(), source, t0, InjectionPlan.NONE);
        });
        return Optional.ofNullable(out);
    }

    private PgOutcome doHold(HoldCommand c, InjectionPlan plan, String source) {
        long t0 = System.nanoTime();
        String key = c.idempotencyKey();
        if (plan.skipProcessing()) {
            return skipped(OpType.HOLD, source, key, null, c.participationId(), c.amount(), plan, t0);
        }
        PgOperation ex = ops.findByIdempotencyKey(key).orElse(null);
        if (ex != null) {
            return replayOrConflict(ex, OpType.HOLD, c.fingerprint(), source, t0, plan);
        }

        PgHold tomb = holds.findByHoldKey(key).filter(PgHold::isTombstone).orElse(null);
        PgHold hold;
        String failCode = null;
        String message = null;
        if (tomb != null) {
            hold = tomb; // 해제가 먼저 도착한 키: 상태는 RELEASED 그대로 두고 보류는 거절
            failCode = "CANCELLED_BY_RELEASE";
            message = "해제가 먼저 도착한 요청이라 보류하지 않았어요";
        } else {
            HoldStatus status = HoldStatus.HELD;
            if (plan.fail()) {
                status = HoldStatus.FAILED;
                failCode = "INJECTED_FAILURE";
                message = "장애 주입: 요청 실패";
            } else if (c.cardFailCode() != null) {
                status = HoldStatus.FAILED;
                failCode = c.cardFailCode();
                message = c.cardFailMessage();
            }
            hold = new PgHold(key, c.participationId(), c.amount(), c.methodCode(), status);
            hold.setFailCode(failCode);
            hold.setMessage(message);
            holds.saveAndFlush(hold);
            if (status == HoldStatus.HELD) {
                hold.setPgTxId(String.format("PGTX-%06d", hold.getId()));
            }
        }

        boolean success = failCode == null;
        PgOperation op = new PgOperation(key, OpType.HOLD, c.fingerprint(), success ? OK : FAIL,
                hold.getStatus().name(), key, success ? hold.getPgTxId() : null, c.participationId(), c.amount(),
                failCode, message);
        ops.saveAndFlush(op);
        PgResponse r = fromOp(op, hold.getStatus().name(), false, null);
        log(OpType.HOLD, source, key, null, c.participationId(), c.amount(), r, r.result(), plan, t0);
        return PgOutcome.of(200, r);
    }

    // ---------------------------------------------------------------- 확정

    public PgOutcome capture(CaptureCommand c, InjectionPlan plan, String source) {
        return locked(c.holdIdempotencyKey(), () -> doCapture(c, plan, source));
    }

    private PgOutcome doCapture(CaptureCommand c, InjectionPlan plan, String source) {
        long t0 = System.nanoTime();
        String key = c.idempotencyKey();
        if (plan.skipProcessing()) {
            return skipped(OpType.CAPTURE, source, key, c.holdIdempotencyKey(), null, c.amount(), plan, t0);
        }
        PgOperation ex = ops.findByIdempotencyKey(key).orElse(null);
        if (ex != null) {
            return replayOrConflict(ex, OpType.CAPTURE, c.fingerprint(), source, t0, plan);
        }
        PgHold hold = holds.findByHoldKey(c.holdIdempotencyKey()).orElse(null);
        if (plan.fail()) {
            return injectedFail(OpType.CAPTURE, source, key, c.holdIdempotencyKey(), hold, c.amount(), plan, t0);
        }

        String failCode = null;
        String message = null;
        if (hold == null || hold.getStatus() == HoldStatus.FAILED) {
            failCode = "NOT_HELD";
            message = "확정할 보류가 없어요";
        } else if (hold.getStatus() == HoldStatus.RELEASED) {
            failCode = "ALREADY_RELEASED";
            message = "이미 해제된 보류예요";
        } else if (hold.getStatus() == HoldStatus.CAPTURED) {
            failCode = "ALREADY_CAPTURED";
            message = "이미 확정된 보류예요";
        } else if (hold.getAmount() != c.amount()) {
            failCode = "AMOUNT_MISMATCH";
            message = "보류 금액과 확정 금액이 달라요";
        }
        if (failCode == null) {
            hold.changeStatus(HoldStatus.CAPTURED);
        }
        String status = hold == null ? "NONE" : hold.getStatus().name();
        PgOperation op = new PgOperation(key, OpType.CAPTURE, c.fingerprint(), failCode == null ? OK : FAIL, status,
                c.holdIdempotencyKey(), hold == null ? null : hold.getPgTxId(),
                hold == null ? null : hold.getParticipationId(), c.amount(), failCode, message);
        ops.saveAndFlush(op);
        PgResponse r = fromOp(op, status, false, null);
        log(OpType.CAPTURE, source, key, c.holdIdempotencyKey(), op.getParticipationId(), c.amount(), r, r.result(),
                plan, t0);
        return PgOutcome.of(200, r);
    }

    // ---------------------------------------------------------------- 해제

    public PgOutcome release(ReleaseCommand c, InjectionPlan plan, String source) {
        return locked(c.holdIdempotencyKey(), () -> doRelease(c, plan, source));
    }

    private PgOutcome doRelease(ReleaseCommand c, InjectionPlan plan, String source) {
        long t0 = System.nanoTime();
        String key = c.idempotencyKey();
        if (plan.skipProcessing()) {
            return skipped(OpType.RELEASE, source, key, c.holdIdempotencyKey(), null, null, plan, t0);
        }
        PgOperation ex = ops.findByIdempotencyKey(key).orElse(null);
        if (ex != null) {
            return replayOrConflict(ex, OpType.RELEASE, c.fingerprint(), source, t0, plan);
        }
        PgHold hold = holds.findByHoldKey(c.holdIdempotencyKey()).orElse(null);
        if (plan.fail()) {
            return injectedFail(OpType.RELEASE, source, key, c.holdIdempotencyKey(), hold, null, plan, t0);
        }

        boolean replayedState = false;
        String failCode = null;
        String message = null;
        if (hold == null) {
            // 해제가 먼저 도착: 이 키로 나중에 오는 보류는 CANCELLED_BY_RELEASE
            hold = new PgHold(c.holdIdempotencyKey(), null, null, null, HoldStatus.RELEASED);
            hold.setTombstone(true);
            holds.saveAndFlush(hold);
        } else if (hold.getStatus() == HoldStatus.HELD) {
            hold.changeStatus(HoldStatus.RELEASED);
        } else if (hold.getStatus() == HoldStatus.RELEASED) {
            replayedState = true;
        } else if (hold.getStatus() == HoldStatus.CAPTURED) {
            failCode = "ALREADY_CAPTURED";
            message = "이미 확정된 결제라 해제할 수 없어요";
        }
        // FAILED: 잡힌 돈이 없으니 SUCCESS, 상태는 FAILED 그대로
        String status = hold.getStatus().name();
        PgOperation op = new PgOperation(key, OpType.RELEASE, c.fingerprint(), failCode == null ? OK : FAIL, status,
                c.holdIdempotencyKey(), hold.getPgTxId(), hold.getParticipationId(), hold.getAmount(), failCode,
                message);
        ops.saveAndFlush(op);
        PgResponse r = fromOp(op, status, replayedState, null);
        log(OpType.RELEASE, source, key, c.holdIdempotencyKey(), hold.getParticipationId(), hold.getAmount(), r,
                r.result(), plan, t0);
        return PgOutcome.of(200, r);
    }

    // ---------------------------------------------------------------- 조회

    public PgOutcome inquire(String key, InjectionPlan plan, String source) {
        return tx.execute(s -> {
            long t0 = System.nanoTime();
            if (plan.skipProcessing()) {
                return skipped(OpType.INQUIRE, source, key, null, null, null, plan, t0);
            }
            if (plan.fail()) {
                PgResponse r = new PgResponse(FAIL, "NONE", key, null, null, "INJECTED_FAILURE",
                        "장애 주입: 요청 실패", false, null);
                log(OpType.INQUIRE, source, key, null, null, null, r, FAIL, plan, t0);
                return PgOutcome.of(200, r);
            }
            PgOperation op = ops.findByIdempotencyKey(key).orElse(null);
            PgResponse r;
            if (op == null) {
                r = new PgResponse(UNKNOWN, "NONE", key, null, null, null, "PG가 받은 적 없는 키예요", false, null);
            } else {
                r = fromOp(op, currentStatus(op), false, op.getOperation().name());
            }
            Long pid = op == null ? null : op.getParticipationId();
            log(OpType.INQUIRE, source, key, op == null ? null : op.getHoldKey(), pid, r.amount(), r, r.result(),
                    plan, t0);
            return PgOutcome.of(200, r);
        });
    }

    // ---------------------------------------------------------------- 공통

    /** 장애 주입 "요청 실패"를 확정·해제에 적용: 처리하지 않고 FAIL. 키를 저장하지 않아 같은 키 재시도가 막히지 않는다. */
    private PgOutcome injectedFail(OpType type, String source, String key, String holdKey, PgHold hold,
                                   Long amount, InjectionPlan plan, long t0) {
        String status = hold == null ? "NONE" : hold.getStatus().name();
        PgResponse r = new PgResponse(FAIL, status, key, hold == null ? null : hold.getPgTxId(), amount,
                "INJECTED_FAILURE", "장애 주입: 요청 실패", false, null);
        log(type, source, key, holdKey, hold == null ? null : hold.getParticipationId(), amount, r, FAIL, plan, t0);
        return PgOutcome.of(200, r);
    }

    private PgOutcome skipped(OpType type, String source, String key, String holdKey, Long participationId,
                              Long amount, InjectionPlan plan, long t0) {
        ledger.save(new LedgerEntry(type, source, key, holdKey, participationId, amount, "NO_PROCESS", null, null,
                null, false, plan.faultLabel(), plan.delayMs(), elapsedMs(t0)));
        return PgOutcome.skipped();
    }

    private PgOutcome replayOrConflict(PgOperation ex, OpType type, String fingerprint, String source,
                                       long t0, InjectionPlan plan) {
        if (ex.getOperation() != type || !ex.getFingerprint().equals(fingerprint)) {
            PgResponse r = new PgResponse(FAIL, "NONE", ex.getIdempotencyKey(), null, null, "IDEMPOTENCY_CONFLICT",
                    "같은 키로 다른 내용의 요청이에요", false, null);
            log(type, source, ex.getIdempotencyKey(), null, null, null, r, "CONFLICT", plan, t0);
            return PgOutcome.of(409, r);
        }
        PgResponse r = fromOp(ex, currentStatus(ex), true, null);
        log(type, source, ex.getIdempotencyKey(), Objects.equals(ex.getHoldKey(), ex.getIdempotencyKey()) ? null : ex.getHoldKey(),
                ex.getParticipationId(), ex.getAmount(), r, r.result(), plan, t0);
        return PgOutcome.of(200, r);
    }

    /** 보류 키의 상태는 그 뒤 확정·해제로 바뀌므로 현재 값을 보여 준다. 나머지는 저장된 값. */
    private String currentStatus(PgOperation op) {
        if (op.getOperation() == OpType.HOLD) {
            return holds.findByHoldKey(op.getIdempotencyKey()).map(h -> h.getStatus().name()).orElse(op.getStatus());
        }
        return op.getStatus();
    }

    private PgResponse fromOp(PgOperation op, String status, boolean replayed, String operation) {
        return new PgResponse(op.getResult(), status, op.getIdempotencyKey(), op.getPgTxId(), op.getAmount(),
                op.getFailCode(), op.getMessage(), replayed, operation);
    }

    private void log(OpType type, String source, String key, String holdKey, Long participationId, Long amount,
                     PgResponse r, String result, InjectionPlan plan, long t0) {
        ledger.save(new LedgerEntry(type, source, key, holdKey, participationId, amount, result, r.status(),
                r.failCode(), r.pgTxId(), r.replayed(), plan.faultLabel(), plan.delayMs(), elapsedMs(t0)));
    }

    private static long elapsedMs(long t0) {
        return (System.nanoTime() - t0) / 1_000_000;
    }

    /** 키별 락 + 트랜잭션. 락은 커밋이 끝난 뒤에 푼다. 키 충돌(유일 제약)이 나면 한 번 다시 시도한다. */
    private <T> T locked(String lockKey, Supplier<T> body) {
        ReentrantLock lock = locks[(lockKey.hashCode() & 0x7fffffff) % locks.length];
        lock.lock();
        try {
            for (int attempt = 0; ; attempt++) {
                try {
                    return tx.execute(s -> body.get());
                } catch (DataIntegrityViolationException e) {
                    if (attempt >= 1) {
                        throw e;
                    }
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** 결제창이 보낸 콜백의 전송 결과를 보류 행에 남긴다. */
    public void recordCallback(String holdKey, int attempts, boolean delivered) {
        tx.executeWithoutResult(s -> holds.findByHoldKey(holdKey).ifPresent(h -> h.markCallback(attempts, delivered)));
    }

    /** 측정 사이에 원장을 비운다(장애 주입 설정은 그대로). */
    public void resetLedger() {
        tx.executeWithoutResult(s -> {
            ledger.deleteAllInBatch();
            ops.deleteAllInBatch();
            holds.deleteAllInBatch();
        });
    }
}
