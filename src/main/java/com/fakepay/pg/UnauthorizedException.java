package com.fakepay.pg;

/** 서명이 없거나 틀림. HTTP 401, 본문은 처리하지 않는다. */
public class UnauthorizedException extends RuntimeException {

    public UnauthorizedException() {
        super("서명이 올바르지 않아요");
    }
}
