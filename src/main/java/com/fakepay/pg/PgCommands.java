package com.fakepay.pg;

/** 서비스에 넘기는 요청 값 묶음. */
public final class PgCommands {

    private PgCommands() {
    }

    /** cardFailCode: 결제창이 카드 번호 규칙으로 정한 거절 이유(없으면 null). */
    public record HoldCommand(String idempotencyKey, long participationId, long amount, String methodCode,
                              String cardFailCode, String cardFailMessage) {

        public String fingerprint() {
            return "HOLD|" + participationId + "|" + amount + "|" + methodCode;
        }
    }

    public record CaptureCommand(String idempotencyKey, String holdIdempotencyKey, long amount) {

        public String fingerprint() {
            return "CAPTURE|" + holdIdempotencyKey + "|" + amount;
        }
    }

    public record ReleaseCommand(String idempotencyKey, String holdIdempotencyKey) {

        public String fingerprint() {
            return "RELEASE|" + holdIdempotencyKey;
        }
    }
}
