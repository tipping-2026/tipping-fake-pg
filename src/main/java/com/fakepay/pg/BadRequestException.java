package com.fakepay.pg;

/** 계약 위반 요청(필드 누락·금액 형식 등). HTTP 400. */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}
