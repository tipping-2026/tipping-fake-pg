package com.fakepay.window;

import com.fakepay.pg.PgCommands.HoldCommand;
import com.fakepay.sign.HmacSigner;

/** 결제창 주소 파라미터(계약 4.1). 서명 대상이라 원문 문자열을 그대로 들고 있다. */
public record WindowParams(String participationId, String amount, String idempotencyKey, String methodCode,
                           String returnUrl, String callbackUrl, String expiresAt, String sig) {

    public String canonical() {
        return HmacSigner.windowCanonical(participationId, amount, idempotencyKey, methodCode, returnUrl,
                callbackUrl, expiresAt);
    }

    public HoldCommand toCommand(String cardFailCode, String cardFailMessage) {
        return new HoldCommand(idempotencyKey, Long.parseLong(participationId), Long.parseLong(amount), methodCode,
                cardFailCode, cardFailMessage);
    }

    public long amountValue() {
        return Long.parseLong(amount);
    }
}
