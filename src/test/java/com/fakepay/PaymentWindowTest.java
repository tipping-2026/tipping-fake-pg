package com.fakepay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fakepay.domain.OpType;
import com.fakepay.fault.FaultPreset;
import com.fakepay.sign.HmacSigner;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

class PaymentWindowTest extends AbstractPgTest {

    private static final String RETURN_URL = "http://localhost:5173/payments/return?participationId=7";

    private Map<String, String> windowParams(String key, long expiresAt) {
        Map<String, String> q = new LinkedHashMap<>();
        q.put("participationId", "7");
        q.put("amount", "39000");
        q.put("idempotencyKey", key);
        q.put("methodCode", "CARD");
        q.put("returnUrl", RETURN_URL);
        q.put("callbackUrl", RECEIVER.url());
        q.put("expiresAt", String.valueOf(expiresAt));
        String canonical = HmacSigner.windowCanonical("7", "39000", key, "CARD", RETURN_URL, RECEIVER.url(),
                String.valueOf(expiresAt));
        q.put("sig", HmacSigner.hmacHex(SECRET, canonical.getBytes(StandardCharsets.UTF_8)));
        return q;
    }

    private Map<String, String> validEasy(String key) {
        long exp = Instant.now().getEpochSecond() + 600;
        Map<String, String> q = windowParams(key, exp);
        q.put("methodCode", "EASY");
        q.put("sig", HmacSigner.hmacHex(SECRET, HmacSigner.windowCanonical("7", "39000", key, "EASY", RETURN_URL,
                RECEIVER.url(), String.valueOf(exp)).getBytes(StandardCharsets.UTF_8)));
        return q;
    }

    private MockHttpServletRequestBuilder payEasy(Map<String, String> q, String phone, String pin) {
        return withParams(post("/pay"), q).param("phone", phone).param("easyPin", pin);
    }

    private Map<String, String> valid(String key) {
        return windowParams(key, Instant.now().getEpochSecond() + 600);
    }

    private MockHttpServletRequestBuilder withParams(MockHttpServletRequestBuilder b, Map<String, String> q) {
        q.forEach(b::param);
        return b;
    }

    private MockHttpServletRequestBuilder pay(Map<String, String> q, String card) {
        MockHttpServletRequestBuilder b = withParams(post("/pay"), q);
        return b.param("cardNumber", card).param("cardExpiry", "12/30").param("cardCvc", "123");
    }

    // ---------------------------------------------------------------- 창 주소 검증

    @Test
    void showsFormWithBannerAmountAndInputAttributes() throws Exception {
        mvc.perform(withParams(get("/pay"), valid("P7-HOLD-1"))).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("시연용 가짜 결제대행사 · 실제 결제가 일어나지 않아요")))
                .andExpect(content().string(Matchers.containsString("39,000원")))
                .andExpect(content().string(Matchers.containsString("autocomplete=\"cc-number\"")))
                .andExpect(content().string(Matchers.containsString("autocomplete=\"cc-exp\"")))
                .andExpect(content().string(Matchers.containsString("inputmode=\"numeric\"")));
        getJson("/pg/admin/holds").andExpect(jsonPath("$.length()").value(0)); // 열기만 해서는 보류가 생기지 않는다
    }

    @Test
    void tamperedAmountIsRejectedWithoutRedirectOrHold() throws Exception {
        Map<String, String> q = valid("P7-HOLD-1");
        q.put("amount", "1");
        mvc.perform(withParams(get("/pay"), q)).andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().string(Matchers.containsString("INVALID_SIGNATURE")));
        mvc.perform(pay(q, "4242424242424242")).andExpect(status().isForbidden());
        getJson("/pg/admin/holds").andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void foreignCallbackUrlIsRejectedEvenIfSigned() throws Exception {
        String evil = "http://evil.example/steal";
        Map<String, String> q = valid("P7-HOLD-1");
        q.put("callbackUrl", evil);
        long exp = Long.parseLong(q.get("expiresAt"));
        q.put("sig", HmacSigner.hmacHex(SECRET, HmacSigner.windowCanonical("7", "39000", "P7-HOLD-1", "CARD",
                RETURN_URL, evil, String.valueOf(exp)).getBytes(StandardCharsets.UTF_8)));
        mvc.perform(withParams(get("/pay"), q)).andExpect(status().isForbidden())
                .andExpect(content().string(Matchers.containsString("INVALID_CALLBACK_URL")));
    }

    @Test
    void expiredWindowCreatesNoHold() throws Exception {
        Map<String, String> q = windowParams("P7-HOLD-1", Instant.now().getEpochSecond() - 5);
        mvc.perform(withParams(get("/pay"), q)).andExpect(status().isGone())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().string(Matchers.containsString("EXPIRED_WINDOW")));
        mvc.perform(pay(q, "4242424242424242")).andExpect(status().isGone());
        getJson("/pg/admin/holds").andExpect(jsonPath("$.length()").value(0));
        assertThat(RECEIVER.received()).isEmpty();
    }

    @Test
    void unknownMethodCodeIsBadRequest() throws Exception {
        Map<String, String> q = valid("P7-HOLD-1");
        q.put("methodCode", "BANK");
        long exp = Long.parseLong(q.get("expiresAt"));
        q.put("sig", HmacSigner.hmacHex(SECRET, HmacSigner.windowCanonical("7", "39000", "P7-HOLD-1", "BANK",
                RETURN_URL, RECEIVER.url(), String.valueOf(exp)).getBytes(StandardCharsets.UTF_8)));
        mvc.perform(withParams(get("/pay"), q)).andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- 결제 → 콜백 → 이동

    @Test
    void successfulPaymentSendsSignedCallbackThenRedirects() throws Exception {
        Map<String, String> q = valid("P7-HOLD-1");

        mvc.perform(pay(q, "4242 4242 4242 4242")).andExpect(status().isFound())
                .andExpect(header().string("Location", RETURN_URL + "&result=SUCCESS&idempotencyKey=P7-HOLD-1"));

        // 콜백은 리다이렉트 응답이 나오기 전에 이미 도착해 있어야 한다
        assertThat(RECEIVER.received()).hasSize(1);
        CallbackReceiver.Received cb = RECEIVER.received().get(0);
        assertThat(HmacSigner.verify(SECRET, cb.body().getBytes(StandardCharsets.UTF_8), cb.signature())).isTrue();
        assertThat((String) JsonPath.read(cb.body(), "$.idempotencyKey")).isEqualTo("P7-HOLD-1");
        assertThat((Integer) JsonPath.read(cb.body(), "$.participationId")).isEqualTo(7);
        assertThat((Integer) JsonPath.read(cb.body(), "$.amount")).isEqualTo(39000);
        assertThat((String) JsonPath.read(cb.body(), "$.methodCode")).isEqualTo("CARD");
        assertThat((String) JsonPath.read(cb.body(), "$.result")).isEqualTo("SUCCESS");
        assertThat((String) JsonPath.read(cb.body(), "$.pgTxId")).startsWith("PGTX-");
        assertThat((Object) JsonPath.read(cb.body(), "$.failCode")).isNull();
        assertThat((String) JsonPath.read(cb.body(), "$.occurredAt")).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}");

        getJson("/pg/admin/holds?participationId=7").andExpect(jsonPath("$[0].status").value("HELD"))
                .andExpect(jsonPath("$[0].callbackDelivered").value(true));
    }

    @Test
    void reopeningTheWindowRedirectsWithStoredResultAndCreatesNoSecondHold() throws Exception {
        Map<String, String> q = valid("P7-HOLD-1");
        mvc.perform(pay(q, "4242424242424242")).andExpect(status().isFound());

        mvc.perform(withParams(get("/pay"), q)).andExpect(status().isFound())
                .andExpect(header().string("Location", Matchers.containsString("result=SUCCESS")));
        mvc.perform(pay(q, "4242424242424242")).andExpect(status().isFound())
                .andExpect(header().string("Location", Matchers.containsString("result=SUCCESS")));

        assertThat(RECEIVER.received()).hasSize(1); // 콜백도 다시 보내지 않는다
        getJson("/pg/admin/holds?participationId=7").andExpect(jsonPath("$.length()").value(1));
        getJson("/pg/admin/ledger/summary").andExpect(jsonPath("$.doubleHoldViolations").value(0));
    }

    @Test
    void declinedCardRecordsFailAndCallsBackFail() throws Exception {
        mvc.perform(pay(valid("P7-HOLD-1"), "4000 0000 0000 0002")).andExpect(status().isFound())
                .andExpect(header().string("Location", Matchers.containsString("result=FAIL")));

        CallbackReceiver.Received cb = RECEIVER.received().get(0);
        assertThat((String) JsonPath.read(cb.body(), "$.result")).isEqualTo("FAIL");
        assertThat((String) JsonPath.read(cb.body(), "$.failCode")).isEqualTo("CARD_DECLINED");
        assertThat((Object) JsonPath.read(cb.body(), "$.pgTxId")).isNull();
        getJson("/pg/admin/holds").andExpect(jsonPath("$[0].status").value("FAILED"));

        mvc.perform(pay(valid("P7-HOLD-2"), "4111 1111 1111 1111")).andExpect(status().isFound());
        assertThat((String) JsonPath.read(RECEIVER.received().get(1).body(), "$.failCode"))
                .isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void malformedCardShowsErrorAndDoesNotConsumeTheKey() throws Exception {
        Map<String, String> q = valid("P7-HOLD-1");
        mvc.perform(pay(q, "12")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("카드 번호를 확인해 주세요")));
        getJson("/pg/admin/holds").andExpect(jsonPath("$.length()").value(0));

        mvc.perform(pay(q, "4242424242424242")).andExpect(status().isFound());
    }

    @Test
    void callbackIsRetriedWithSameBodyAndSignatureUntilTiptingAnswers200() throws Exception {
        RECEIVER.failNext(2); // 처음 두 번은 500 → 재전송 간격은 테스트 설정(50ms, 50ms)

        mvc.perform(pay(valid("P7-HOLD-1"), "4242424242424242")).andExpect(status().isFound())
                .andExpect(header().string("Location", Matchers.containsString("result=SUCCESS"))); // 콜백 실패와 무관

        List<CallbackReceiver.Received> all = RECEIVER.await(3, 3000);
        assertThat(all).hasSize(3);
        assertThat(all.get(1).body()).isEqualTo(all.get(0).body());
        assertThat(all.get(2).signature()).isEqualTo(all.get(0).signature());
        Thread.sleep(300);
        assertThat(RECEIVER.received()).hasSize(3); // 200을 받으면 멈춘다
        getJson("/pg/admin/holds").andExpect(jsonPath("$[0].callbackAttempts").value(3))
                .andExpect(jsonPath("$[0].callbackDelivered").value(true));
    }

    @Test
    void callbackGivesUpAfterConfiguredRetriesAndHoldStaysHeld() throws Exception {
        RECEIVER.failNext(100);

        mvc.perform(pay(valid("P7-HOLD-1"), "4242424242424242")).andExpect(status().isFound());

        // 테스트 설정: 첫 전송 + 재전송 2회
        assertThat(RECEIVER.await(3, 3000)).hasSize(3);
        Thread.sleep(300);
        assertThat(RECEIVER.received()).hasSize(3);
        getJson("/pg/admin/holds").andExpect(jsonPath("$[0].status").value("HELD"))
                .andExpect(jsonPath("$[0].callbackDelivered").value(false));
    }

    // ---------------------------------------------------------------- 장애 주입이 결제창에 미치는 영향

    @Test
    void injectedHoldFailureShowsFailToTippingWithInjectedFailureCode() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/pg/admin/faults/HOLD")
                .contentType("application/json").content("{\"failureRatePercent\":100}"));

        mvc.perform(pay(valid("P7-HOLD-1"), "4242424242424242")).andExpect(status().isFound())
                .andExpect(header().string("Location", Matchers.containsString("result=FAIL")));
        assertThat((String) JsonPath.read(RECEIVER.received().get(0).body(), "$.failCode"))
                .isEqualTo("INJECTED_FAILURE");
    }

    @Test
    void noResponseOnHoldRecordsHoldAndSendsPendingToBrowser() throws Exception {
        faults.applyPreset(FaultPreset.DROP, List.of(OpType.HOLD));

        mvc.perform(pay(valid("P7-HOLD-1"), "4242424242424242")).andExpect(status().isFound())
                .andExpect(header().string("Location", Matchers.containsString("result=PENDING")));

        getJson("/pg/admin/holds").andExpect(jsonPath("$[0].status").value("HELD"));
        assertThat(RECEIVER.received()).hasSize(1); // 콜백은 장애 주입 대상이 아니다(계약 9절)
    }

    @Test
    void slowHoldDelaysTheRedirect() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/pg/admin/faults/HOLD")
                .contentType("application/json").content("{\"delaySeconds\":0.3}"));

        long t0 = System.nanoTime();
        mvc.perform(pay(valid("P7-HOLD-1"), "4242424242424242")).andExpect(status().isFound());

        assertThat((System.nanoTime() - t0) / 1_000_000).isGreaterThanOrEqualTo(300);
    }

    // ---------------------------------------------------------------- 간편결제(EASY)

    @Test
    void easyWindowShowsPhoneAndPinInsteadOfCardFields() throws Exception {
        mvc.perform(withParams(get("/pay"), validEasy("P7-HOLD-1"))).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("name=\"phone\"")))
                .andExpect(content().string(Matchers.containsString("autocomplete=\"tel\"")))
                .andExpect(content().string(Matchers.containsString("name=\"easyPin\"")))
                .andExpect(content().string(Matchers.containsString("inputmode=\"numeric\"")))
                .andExpect(content().string(Matchers.not(Matchers.containsString("name=\"cardNumber\""))))
                .andExpect(content().string(Matchers.containsString("실제 결제가 일어나지 않아요")));
    }

    @Test
    void easyPaymentHoldsAndCallsBackWithEasyMethodCode() throws Exception {
        mvc.perform(payEasy(validEasy("P7-HOLD-1"), "010-1234-5678", "123456")).andExpect(status().isFound())
                .andExpect(header().string("Location", Matchers.containsString("result=SUCCESS")));

        CallbackReceiver.Received cb = RECEIVER.received().get(0);
        assertThat(HmacSigner.verify(SECRET, cb.body().getBytes(StandardCharsets.UTF_8), cb.signature())).isTrue();
        assertThat((String) JsonPath.read(cb.body(), "$.methodCode")).isEqualTo("EASY");
        assertThat((String) JsonPath.read(cb.body(), "$.result")).isEqualTo("SUCCESS");
        assertThat((String) JsonPath.read(cb.body(), "$.pgTxId")).startsWith("PGTX-");
        getJson("/pg/admin/holds?participationId=7").andExpect(jsonPath("$[0].methodCode").value("EASY"))
                .andExpect(jsonPath("$[0].status").value("HELD"));

        // 확정은 holdIdempotencyKey 기준이라 수단과 무관하다
        signedPost("/pg/captures", captureJson("P7-CAPTURE-1", "P7-HOLD-1", 39000))
                .andExpect(jsonPath("$.result").value("SUCCESS")).andExpect(jsonPath("$.status").value("CAPTURED"));
    }

    @Test
    void easyPhoneEndingWith0000IsDeclinedAnd1111IsInsufficient() throws Exception {
        mvc.perform(payEasy(validEasy("P7-HOLD-1"), "01012340000", "123456")).andExpect(status().isFound())
                .andExpect(header().string("Location", Matchers.containsString("result=FAIL")));
        mvc.perform(payEasy(validEasy("P7-HOLD-2"), "01012341111", "123456")).andExpect(status().isFound());

        assertThat((String) JsonPath.read(RECEIVER.received().get(0).body(), "$.failCode")).isEqualTo("CARD_DECLINED");
        assertThat((String) JsonPath.read(RECEIVER.received().get(1).body(), "$.failCode"))
                .isEqualTo("INSUFFICIENT_FUNDS");
    }

    @Test
    void easyInvalidInputShowsErrorAndDoesNotConsumeTheKey() throws Exception {
        Map<String, String> q = validEasy("P7-HOLD-1");
        mvc.perform(payEasy(q, "12345", "123456")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("휴대폰 번호를 확인해 주세요")));
        mvc.perform(payEasy(q, "01012345678", "12")).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString("간편 비밀번호 6자리")));
        getJson("/pg/admin/holds").andExpect(jsonPath("$.length()").value(0));

        mvc.perform(payEasy(q, "01012345678", "123456")).andExpect(status().isFound());
    }

    @Test
    void easyHoldViaApiIsAcceptedAndReleasable() throws Exception {
        signedPost("/pg/holds", "{\"idempotencyKey\":\"P8-HOLD-1\",\"participationId\":8,\"amount\":1000,\"methodCode\":\"EASY\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("HELD"));
        signedPost("/pg/releases", releaseJson("P8-RELEASE-1", "P8-HOLD-1")).andExpect(jsonPath("$.status").value("RELEASED"));
    }
}
