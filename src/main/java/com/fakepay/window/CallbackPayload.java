package com.fakepay.window;

/** 서버 간 콜백 본문(계약 5.1). 필드 순서가 곧 JSON 순서다. */
public record CallbackPayload(
        String idempotencyKey,
        long participationId,
        long amount,
        String methodCode,
        String result,
        String pgTxId,
        String failCode,
        String message,
        String occurredAt) {
}
