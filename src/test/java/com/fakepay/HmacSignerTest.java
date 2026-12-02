package com.fakepay;

import static org.assertj.core.api.Assertions.assertThat;

import com.fakepay.sign.HmacSigner;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** 계약 3절·4.2절의 시험값. 티핑 쪽 구현과 같은 값을 내야 한다. */
class HmacSignerTest {

    private static final String SECRET = "test-shared-secret";

    @Test
    void bodySignatureMatchesContractVector() {
        String body = "{\"idempotencyKey\":\"P7-HOLD-1\",\"participationId\":7,\"amount\":39000,\"result\":\"SUCCESS\"}";
        String sig = HmacSigner.hmacHex(SECRET, body.getBytes(StandardCharsets.UTF_8));
        assertThat(sig).isEqualTo("28fe570fa27bd0c0a7087754a98ec1db021a551a7c716b0f1ece3c4a1fcea701");
        assertThat(HmacSigner.verify(SECRET, body.getBytes(StandardCharsets.UTF_8), sig)).isTrue();
    }

    @Test
    void windowSignatureMatchesContractVector() {
        String canonical = HmacSigner.windowCanonical("7", "39000", "P7-HOLD-1", "CARD",
                "http://localhost:5173/payments/return?participationId=7",
                "http://localhost:8080/api/pg/callback", "1796227200");
        assertThat(canonical.split("\n")).hasSize(7);
        assertThat(HmacSigner.hmacHex(SECRET, canonical.getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("2ee7b34380afe5a19c3811a69ff5620264fcfd9ce939226681b84fe963914715");
    }

    @Test
    void rejectsTamperedBodyWrongSignatureAndMissingSignature() {
        byte[] body = "{\"amount\":39000}".getBytes(StandardCharsets.UTF_8);
        String sig = HmacSigner.hmacHex(SECRET, body);
        byte[] tampered = "{\"amount\":1}".getBytes(StandardCharsets.UTF_8);

        assertThat(HmacSigner.verify(SECRET, tampered, sig)).isFalse();
        assertThat(HmacSigner.verify(SECRET, body, "0".repeat(64))).isFalse();
        assertThat(HmacSigner.verify(SECRET, body, null)).isFalse();
        assertThat(HmacSigner.verify("other-secret", body, sig)).isFalse();
    }

    @Test
    void emptyBodyIsSignedAsEmptyString() {
        // 본문이 없으면 빈 문자열에 서명한다(계약 3절)
        assertThat(HmacSigner.hmacHex(SECRET, new byte[0])).hasSize(64);
        assertThat(HmacSigner.verify(SECRET, new byte[0], HmacSigner.hmacHex(SECRET, new byte[0]))).isTrue();
    }
}
