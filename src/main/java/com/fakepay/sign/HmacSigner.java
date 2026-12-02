package com.fakepay.sign;

import com.fakepay.config.PgProperties;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** HMAC-SHA256 서명(계약 3·4.2절). 받은 바이트 그대로 서명·검사한다. */
@Component
public class HmacSigner {

    private final String secret;

    public HmacSigner(PgProperties props) {
        this.secret = props.sharedSecret();
    }

    public String sign(byte[] body) {
        return hmacHex(secret, body);
    }

    public boolean verify(byte[] body, String signature) {
        return verify(secret, body, signature);
    }

    /** 결제창 주소 서명 대상 문자열(4.2절). returnUrl·callbackUrl은 URL 인코딩 전 원문. */
    public static String windowCanonical(String participationId, String amount, String idempotencyKey,
                                         String methodCode, String returnUrl, String callbackUrl,
                                         String expiresAt) {
        return String.join("\n", participationId, amount, idempotencyKey, methodCode,
                returnUrl, callbackUrl, expiresAt);
    }

    public String signWindow(String canonical) {
        return sign(canonical.getBytes(StandardCharsets.UTF_8));
    }

    public boolean verifyWindow(String canonical, String signature) {
        return verify(canonical.getBytes(StandardCharsets.UTF_8), signature);
    }

    public static String hmacHex(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean verify(String secret, byte[] body, String signature) {
        if (signature == null) {
            return false;
        }
        byte[] expected = hmacHex(secret, body).getBytes(StandardCharsets.UTF_8);
        byte[] actual = signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }
}
