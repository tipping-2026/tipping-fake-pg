package com.fakepay.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** 멱등 키 한 개의 "첫 결과". 같은 키가 다시 오면 이 행을 그대로 돌려준다. */
@Entity
@Table(name = "pg_operation", uniqueConstraints = @UniqueConstraint(columnNames = "idempotency_key"))
public class PgOperation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OpType operation;

    /** 같은 키·다른 내용(409) 판별용 요청 지문. */
    @Column(nullable = false, length = 300)
    private String fingerprint;

    @Column(nullable = false, length = 20)
    private String result;
    @Column(length = 20)
    private String status;
    private String holdKey;
    private String pgTxId;
    private Long participationId;
    private Long amount;
    private String failCode;
    private String message;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    protected PgOperation() {
    }

    public PgOperation(String idempotencyKey, OpType operation, String fingerprint, String result,
                       String status, String holdKey, String pgTxId, Long participationId,
                       Long amount, String failCode, String message) {
        this.idempotencyKey = idempotencyKey;
        this.operation = operation;
        this.fingerprint = fingerprint;
        this.result = result;
        this.status = status;
        this.holdKey = holdKey;
        this.pgTxId = pgTxId;
        this.participationId = participationId;
        this.amount = amount;
        this.failCode = failCode;
        this.message = message;
    }

    public Long getId() { return id; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public OpType getOperation() { return operation; }
    public String getFingerprint() { return fingerprint; }
    public String getResult() { return result; }
    public String getStatus() { return status; }
    public String getHoldKey() { return holdKey; }
    public String getPgTxId() { return pgTxId; }
    public Long getParticipationId() { return participationId; }
    public Long getAmount() { return amount; }
    public String getFailCode() { return failCode; }
    public String getMessage() { return message; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
