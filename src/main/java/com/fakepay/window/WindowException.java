package com.fakepay.window;

/** 결제창 오류 화면 사유. returnUrl로 돌려보내지 않고 PG 오류 화면을 낸다(계약 4.2). */
public class WindowException extends RuntimeException {

    private final int status;
    private final String failCode;

    public WindowException(int status, String failCode, String message) {
        super(message);
        this.status = status;
        this.failCode = failCode;
    }

    public int getStatus() {
        return status;
    }

    public String getFailCode() {
        return failCode;
    }
}
