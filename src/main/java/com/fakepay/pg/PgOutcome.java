package com.fakepay.pg;

/** 서비스 처리 결과. `unprocessed`면 "처리 전 끊기" 주입으로 아무것도 처리하지 않았다는 뜻(body는 null). */
public record PgOutcome(int httpStatus, PgResponse body, boolean unprocessed) {

    public static PgOutcome of(int httpStatus, PgResponse body) {
        return new PgOutcome(httpStatus, body, false);
    }

    public static PgOutcome skipped() {
        return new PgOutcome(0, null, true);
    }
}
