package com.fakepay.pg;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 계약 6.1 공통 응답 모양. `operation`은 inquire 응답에만 들어간다. */
public record PgResponse(
        String result,
        String status,
        String idempotencyKey,
        String pgTxId,
        Long amount,
        String failCode,
        String message,
        boolean replayed,
        @JsonInclude(JsonInclude.Include.NON_NULL) String operation) {

    public PgResponse withReplayed(boolean value) {
        return new PgResponse(result, status, idempotencyKey, pgTxId, amount, failCode, message, value, operation);
    }
}
