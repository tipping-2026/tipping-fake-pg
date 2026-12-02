package com.fakepay.window;

import com.fakepay.config.PgProperties;
import com.fakepay.pg.PaymentMethods;
import com.fakepay.sign.HmacSigner;
import java.time.Instant;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 결제창 주소 검증(계약 4.2): 필수값 → 형식 → 서명 → callbackUrl → 결제 수단. 만료는 따로 본다. */
@Component
public class WindowVerifier {

    private final HmacSigner signer;
    private final PgProperties props;

    public WindowVerifier(HmacSigner signer, PgProperties props) {
        this.signer = signer;
        this.props = props;
    }

    public WindowParams verify(Map<String, String> q) {
        WindowParams p = new WindowParams(q.get("participationId"), q.get("amount"), q.get("idempotencyKey"),
                q.get("methodCode"), q.get("returnUrl"), q.get("callbackUrl"), q.get("expiresAt"), q.get("sig"));
        for (String v : new String[]{p.participationId(), p.amount(), p.idempotencyKey(), p.methodCode(),
                p.returnUrl(), p.callbackUrl(), p.expiresAt(), p.sig()}) {
            if (v == null || v.isBlank()) {
                throw new WindowException(400, "INVALID_INPUT", "결제창 주소가 올바르지 않아요 (필수 값 누락)");
            }
        }
        try {
            if (Long.parseLong(p.participationId()) <= 0 || Long.parseLong(p.amount()) <= 0) {
                throw new NumberFormatException();
            }
            Long.parseLong(p.expiresAt());
        } catch (NumberFormatException e) {
            throw new WindowException(400, "INVALID_INPUT", "결제창 주소가 올바르지 않아요 (숫자 형식 오류)");
        }
        if (p.idempotencyKey().length() > 100) {
            throw new WindowException(400, "INVALID_INPUT", "결제창 주소가 올바르지 않아요 (키 길이)");
        }
        if (!signer.verifyWindow(p.canonical(), p.sig())) {
            throw new WindowException(403, "INVALID_SIGNATURE", "결제창 주소의 서명이 올바르지 않아요");
        }
        if (!props.callbackUrl().equals(p.callbackUrl())) {
            throw new WindowException(403, "INVALID_CALLBACK_URL", "허용되지 않은 콜백 주소예요");
        }
        if (!PaymentMethods.isSupported(p.methodCode())) {
            throw new WindowException(400, "INVALID_INPUT", "지원하지 않는 결제 수단이에요: " + p.methodCode());
        }
        return p;
    }

    /** 창 주소 만료(epoch 초)가 지났으면 보류를 만들지 않는다. */
    public void requireNotExpired(WindowParams p) {
        if (Instant.now().getEpochSecond() > Long.parseLong(p.expiresAt())) {
            throw new WindowException(410, "EXPIRED_WINDOW", "결제 가능 시간이 지났어요. 티핑에서 다시 시작해 주세요");
        }
    }
}
