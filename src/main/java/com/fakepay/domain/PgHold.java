package com.fakepay.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** 보류 한 건의 원장 상태. 해제가 먼저 도착한 키는 tombstone=true 행으로 남긴다. */
@Entity
@Table(name = "pg_hold", uniqueConstraints = @UniqueConstraint(columnNames = "hold_key"))
public class PgHold {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "hold_key", nullable = false, length = 100)
    private String holdKey;

    private Long participationId;
    private Long amount;
    private String methodCode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private HoldStatus status;

    private String pgTxId;
    private String failCode;
    private String message;
    private boolean tombstone;

    private int callbackAttempts;
    private LocalDateTime callbackDeliveredAt;

    @Column(nullable = false)
    private LocalDateTime createdAt;
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    protected PgHold() {
    }

    public PgHold(String holdKey, Long participationId, Long amount, String methodCode, HoldStatus status) {
        this.holdKey = holdKey;
        this.participationId = participationId;
        this.amount = amount;
        this.methodCode = methodCode;
        this.status = status;
        this.createdAt = LocalDateTime.now();
        this.updatedAt = this.createdAt;
    }

    public void changeStatus(HoldStatus status) {
        this.status = status;
        this.updatedAt = LocalDateTime.now();
    }

    public void markCallback(int attempts, boolean delivered) {
        this.callbackAttempts = attempts;
        if (delivered) {
            this.callbackDeliveredAt = LocalDateTime.now();
        }
    }

    public Long getId() { return id; }
    public String getHoldKey() { return holdKey; }
    public Long getParticipationId() { return participationId; }
    public Long getAmount() { return amount; }
    public String getMethodCode() { return methodCode; }
    public HoldStatus getStatus() { return status; }
    public String getPgTxId() { return pgTxId; }
    public void setPgTxId(String pgTxId) { this.pgTxId = pgTxId; }
    public String getFailCode() { return failCode; }
    public void setFailCode(String failCode) { this.failCode = failCode; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public boolean isTombstone() { return tombstone; }
    public void setTombstone(boolean tombstone) { this.tombstone = tombstone; }
    public int getCallbackAttempts() { return callbackAttempts; }
    public LocalDateTime getCallbackDeliveredAt() { return callbackDeliveredAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
