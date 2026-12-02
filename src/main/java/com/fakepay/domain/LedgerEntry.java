package com.fakepay.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** 들어온 요청 한 번마다 한 행(재시도·재전송·조회·장애 주입 포함). 측정 스크립트가 읽는다. */
@Entity
@Table(name = "ledger_entry", indexes = {
        @Index(name = "idx_ledger_key", columnList = "idempotencyKey"),
        @Index(name = "idx_ledger_participation", columnList = "participationId")
})
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OpType requestType;

    /** API(서버 간 호출) 또는 WINDOW(결제창). */
    @Column(nullable = false, length = 10)
    private String source;

    private String idempotencyKey;
    private String holdIdempotencyKey;
    private Long participationId;
    private Long amount;

    /** SUCCESS | FAIL | UNKNOWN | CONFLICT | NO_PROCESS */
    @Column(length = 20)
    private String result;
    @Column(length = 20)
    private String status;
    private String failCode;
    private String pgTxId;
    private boolean replayed;

    private boolean faultInjected;
    /** DELAY, FAIL, NO_RESPONSE, NO_RESPONSE_BEFORE 중 하나 이상(쉼표 구분). */
    private String injectedFault;
    private long injectedDelayMs;
    private long latencyMs;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    protected LedgerEntry() {
    }

    public LedgerEntry(OpType requestType, String source, String idempotencyKey, String holdIdempotencyKey,
                       Long participationId, Long amount, String result, String status, String failCode,
                       String pgTxId, boolean replayed, String injectedFault, long injectedDelayMs,
                       long latencyMs) {
        this.requestType = requestType;
        this.source = source;
        this.idempotencyKey = idempotencyKey;
        this.holdIdempotencyKey = holdIdempotencyKey;
        this.participationId = participationId;
        this.amount = amount;
        this.result = result;
        this.status = status;
        this.failCode = failCode;
        this.pgTxId = pgTxId;
        this.replayed = replayed;
        this.injectedFault = injectedFault;
        this.faultInjected = injectedFault != null && !injectedFault.isBlank();
        this.injectedDelayMs = injectedDelayMs;
        this.latencyMs = latencyMs;
    }

    public Long getId() { return id; }
    public OpType getRequestType() { return requestType; }
    public String getSource() { return source; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getHoldIdempotencyKey() { return holdIdempotencyKey; }
    public Long getParticipationId() { return participationId; }
    public Long getAmount() { return amount; }
    public String getResult() { return result; }
    public String getStatus() { return status; }
    public String getFailCode() { return failCode; }
    public String getPgTxId() { return pgTxId; }
    public boolean isReplayed() { return replayed; }
    public boolean isFaultInjected() { return faultInjected; }
    public String getInjectedFault() { return injectedFault; }
    public long getInjectedDelayMs() { return injectedDelayMs; }
    public long getLatencyMs() { return latencyMs; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
