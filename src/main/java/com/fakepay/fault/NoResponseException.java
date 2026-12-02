package com.fakepay.fault;

/** "응답 없음" 주입: 지정한 시간 동안 붙잡은 뒤 응답 없이 연결을 끊는다. */
public class NoResponseException extends RuntimeException {

    public NoResponseException() {
        super("injected: no response", null, false, false);
    }
}
