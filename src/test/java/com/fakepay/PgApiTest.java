package com.fakepay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class PgApiTest extends AbstractPgTest {

    // ---------------------------------------------------------------- 멱등 (QA-3: 이중 결제 0)

    @Test
    void sameHoldKeyTwiceYieldsOneHoldAndSameResult() throws Exception {
        String body = holdJson("P7-HOLD-1", 7, 39000);

        String first = signedPost("/pg/holds", body).andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("SUCCESS"))
                .andExpect(jsonPath("$.status").value("HELD"))
                .andExpect(jsonPath("$.pgTxId").value(org.hamcrest.Matchers.startsWith("PGTX-")))
                .andExpect(jsonPath("$.replayed").value(false))
                .andReturn().getResponse().getContentAsString();
        String pgTxId = com.jayway.jsonpath.JsonPath.read(first, "$.pgTxId");
        signedPost("/pg/holds", body).andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("SUCCESS"))
                .andExpect(jsonPath("$.pgTxId").value(pgTxId))
                .andExpect(jsonPath("$.replayed").value(true));

        getJson("/pg/admin/ledger?idempotencyKey=P7-HOLD-1&type=HOLD").andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.entries[0].replayed").value(false))
                .andExpect(jsonPath("$.entries[1].replayed").value(true));
        getJson("/pg/admin/holds?participationId=7").andExpect(jsonPath("$.length()").value(1));
        getJson("/pg/admin/ledger/summary")
                .andExpect(jsonPath("$.holdsByStatus.HELD").value(1))
                .andExpect(jsonPath("$.replayedCount").value(1))
                .andExpect(jsonPath("$.doubleHoldViolations").value(0));
    }

    @Test
    void sameKeyWithDifferentContentIsConflictAndChangesNothing() throws Exception {
        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(status().isOk());

        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 1000)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.failCode").value("IDEMPOTENCY_CONFLICT"));

        getJson("/pg/admin/holds?participationId=7").andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].amount").value(39000));
    }

    @Test
    void concurrentRequestsWithSameKeyCreateExactlyOneHold() throws Exception {
        String body = holdJson("P9-HOLD-1", 9, 5000);
        int n = 12;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Callable<String> task = () -> signedPost("/pg/holds", body).andReturn().getResponse()
                        .getContentAsString();
                futures.add(pool.submit(task));
            }
            for (Future<String> f : futures) {
                assertThat(f.get()).contains("\"result\":\"SUCCESS\"").contains("PGTX-");
            }
        } finally {
            pool.shutdownNow();
        }

        getJson("/pg/admin/holds?participationId=9").andExpect(jsonPath("$.length()").value(1));
        getJson("/pg/admin/ledger?type=HOLD&idempotencyKey=P9-HOLD-1").andExpect(jsonPath("$.total").value(n));
        getJson("/pg/admin/ledger/summary").andExpect(jsonPath("$.doubleHoldViolations").value(0))
                .andExpect(jsonPath("$.replayedCount").value(n - 1));
    }

    // ---------------------------------------------------------------- 서명·입력 검사

    @Test
    void rejectsMissingOrWrongSignatureWith401() throws Exception {
        String body = holdJson("P7-HOLD-1", 7, 39000);
        mvc.perform(post("/pg/holds").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/pg/holds").contentType(MediaType.APPLICATION_JSON).header("X-Signature", "0".repeat(64))
                .content(body)).andExpect(status().isUnauthorized());
        getJson("/pg/admin/holds").andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void rejectsContractViolationsWith400() throws Exception {
        signedPost("/pg/holds", "{\"idempotencyKey\":\"K1\",\"participationId\":7,\"methodCode\":\"CARD\"}")
                .andExpect(status().isBadRequest());
        signedPost("/pg/holds", "{\"idempotencyKey\":\"K1\",\"participationId\":7,\"amount\":\"39000\",\"methodCode\":\"CARD\"}")
                .andExpect(status().isBadRequest());
        signedPost("/pg/holds", "{\"idempotencyKey\":\"K1\",\"participationId\":7,\"amount\":39000.5,\"methodCode\":\"CARD\"}")
                .andExpect(status().isBadRequest());
        signedPost("/pg/holds", "{\"idempotencyKey\":\"K1\",\"participationId\":7,\"amount\":39000,\"methodCode\":\"BANK\"}")
                .andExpect(status().isBadRequest());
        signedPost("/pg/holds", "not json").andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- 확정·해제·조회

    @Test
    void captureIsIdempotentAndChecksState() throws Exception {
        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(status().isOk());

        signedPost("/pg/captures", captureJson("P7-CAPTURE-1", "P7-HOLD-1", 1)).andExpect(jsonPath("$.failCode").value("AMOUNT_MISMATCH"));
        signedPost("/pg/captures", captureJson("P7-CAPTURE-1", "P7-HOLD-1", 39000))
                .andExpect(status().isConflict()); // 첫 결과(AMOUNT_MISMATCH)의 키를 다른 금액으로 재사용
        signedPost("/pg/captures", captureJson("P7-CAPTURE-2", "P7-HOLD-1", 39000))
                .andExpect(jsonPath("$.result").value("SUCCESS")).andExpect(jsonPath("$.status").value("CAPTURED"))
                .andExpect(jsonPath("$.replayed").value(false));
        signedPost("/pg/captures", captureJson("P7-CAPTURE-2", "P7-HOLD-1", 39000))
                .andExpect(jsonPath("$.result").value("SUCCESS")).andExpect(jsonPath("$.replayed").value(true));
        signedPost("/pg/captures", captureJson("P7-CAPTURE-3", "P7-HOLD-1", 39000))
                .andExpect(jsonPath("$.failCode").value("ALREADY_CAPTURED"));
        signedPost("/pg/captures", captureJson("P8-CAPTURE-1", "P8-HOLD-1", 39000))
                .andExpect(jsonPath("$.failCode").value("NOT_HELD"));
        signedPost("/pg/releases", releaseJson("P7-RELEASE-1", "P7-HOLD-1"))
                .andExpect(jsonPath("$.failCode").value("ALREADY_CAPTURED"));
    }

    @Test
    void releaseFreesHoldAndBlocksCapture() throws Exception {
        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(status().isOk());

        signedPost("/pg/releases", releaseJson("P7-RELEASE-1", "P7-HOLD-1"))
                .andExpect(jsonPath("$.result").value("SUCCESS")).andExpect(jsonPath("$.status").value("RELEASED"))
                .andExpect(jsonPath("$.replayed").value(false));
        signedPost("/pg/releases", releaseJson("P7-RELEASE-1", "P7-HOLD-1"))
                .andExpect(jsonPath("$.replayed").value(true));
        signedPost("/pg/captures", captureJson("P7-CAPTURE-1", "P7-HOLD-1", 39000))
                .andExpect(jsonPath("$.failCode").value("ALREADY_RELEASED"));
    }

    @Test
    void releaseArrivingBeforeHoldCancelsLaterHold() throws Exception {
        signedPost("/pg/releases", releaseJson("P7-RELEASE-1", "P7-HOLD-1"))
                .andExpect(jsonPath("$.result").value("SUCCESS")).andExpect(jsonPath("$.status").value("RELEASED"));

        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000))
                .andExpect(jsonPath("$.result").value("FAIL"))
                .andExpect(jsonPath("$.failCode").value("CANCELLED_BY_RELEASE"))
                .andExpect(jsonPath("$.status").value("RELEASED"));
        getJson("/pg/admin/ledger/summary").andExpect(jsonPath("$.holdsByStatus.HELD").value(0));
    }

    @Test
    void inquireReportsUnknownKeyAndStoredOperations() throws Exception {
        signedPost("/pg/inquire", inquireJson("P7-HOLD-1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("UNKNOWN")).andExpect(jsonPath("$.status").value("NONE"));

        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000));
        signedPost("/pg/inquire", inquireJson("P7-HOLD-1"))
                .andExpect(jsonPath("$.result").value("SUCCESS")).andExpect(jsonPath("$.status").value("HELD"))
                .andExpect(jsonPath("$.operation").value("HOLD")).andExpect(jsonPath("$.pgTxId").value(org.hamcrest.Matchers.startsWith("PGTX-")));

        signedPost("/pg/captures", captureJson("P7-CAPTURE-1", "P7-HOLD-1", 39000));
        signedPost("/pg/inquire", inquireJson("P7-HOLD-1")).andExpect(jsonPath("$.status").value("CAPTURED"));
        signedPost("/pg/inquire", inquireJson("P7-CAPTURE-1")).andExpect(jsonPath("$.operation").value("CAPTURE"));
    }

    // ---------------------------------------------------------------- 헬스

    @Test
    void healthFollowsHoldFaultInjection() throws Exception {
        getJson("/pg/health").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));

        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)); // 서명 없는 헬스 경로는 영향 없음
        faults.applyPreset(com.fakepay.fault.FaultPreset.SLOW, List.of(com.fakepay.domain.OpType.HOLD));
        getJson("/pg/health").andExpect(status().isServiceUnavailable());

        faults.reset();
        faults.applyPreset(com.fakepay.fault.FaultPreset.SLOW, List.of(com.fakepay.domain.OpType.CAPTURE));
        getJson("/pg/health").andExpect(status().isOk()); // 보류 장애가 아니면 정상
    }

    // ---------------------------------------------------------------- 장애 주입 (P-02)

    @Test
    void injectedFailureOnHoldRecordsFailedAndIsReplayed() throws Exception {
        mvc.perform(post("/pg/admin/faults/preset/fail30?types=HOLD")).andExpect(status().isOk());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/pg/admin/faults/HOLD")
                .contentType(MediaType.APPLICATION_JSON).content("{\"failureRatePercent\":100}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.severity").value("danger"));

        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("FAIL")).andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failCode").value("INJECTED_FAILURE")).andExpect(jsonPath("$.pgTxId").doesNotExist());
        getJson("/pg/admin/ledger?type=HOLD").andExpect(jsonPath("$.entries[0].faultInjected").value(true))
                .andExpect(jsonPath("$.entries[0].injectedFault").value("FAIL"));

        // 같은 키는 첫 결과(FAIL) 그대로: 새 시도는 새 키(attempt+1)로 해야 한다
        faults.reset();
        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(jsonPath("$.result").value("FAIL"))
                .andExpect(jsonPath("$.replayed").value(true));
        signedPost("/pg/holds", holdJson("P7-HOLD-2", 7, 39000)).andExpect(jsonPath("$.result").value("SUCCESS"));
    }

    @Test
    void injectedFailureOnCaptureDoesNotPoisonTheKey() throws Exception {
        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/pg/admin/faults/CAPTURE")
                .contentType(MediaType.APPLICATION_JSON).content("{\"failureRatePercent\":100}"));

        signedPost("/pg/captures", captureJson("P7-CAPTURE-1", "P7-HOLD-1", 39000))
                .andExpect(jsonPath("$.failCode").value("INJECTED_FAILURE")).andExpect(jsonPath("$.status").value("HELD"));

        faults.reset();
        signedPost("/pg/captures", captureJson("P7-CAPTURE-1", "P7-HOLD-1", 39000))
                .andExpect(jsonPath("$.result").value("SUCCESS")).andExpect(jsonPath("$.status").value("CAPTURED"));
    }

    @Test
    void injectedDelayProcessesFirstThenDelaysResponse() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/pg/admin/faults/HOLD")
                .contentType(MediaType.APPLICATION_JSON).content("{\"delaySeconds\":0.4}"));

        long t0 = System.nanoTime();
        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(jsonPath("$.result").value("SUCCESS"));
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        assertThat(elapsedMs).isGreaterThanOrEqualTo(400);
        getJson("/pg/admin/ledger?type=HOLD").andExpect(jsonPath("$.entries[0].injectedFault").value("DELAY"))
                .andExpect(jsonPath("$.entries[0].injectedDelayMs").value(400));
    }

    @Test
    void noResponseStillRecordsTheHoldSoInquireCanRecoverIt() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/pg/admin/faults/HOLD")
                .contentType(MediaType.APPLICATION_JSON).content("{\"noResponse\":true}"));

        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(status().isServiceUnavailable())
                .andExpect(content().string(""));

        faults.reset();
        signedPost("/pg/inquire", inquireJson("P7-HOLD-1")).andExpect(jsonPath("$.result").value("SUCCESS"))
                .andExpect(jsonPath("$.status").value("HELD")); // 돈은 잡혔는데 응답만 잃은 경우
        // 같은 키 재시도도 두 번째 보류를 만들지 않는다
        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(jsonPath("$.replayed").value(true));
        getJson("/pg/admin/holds").andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void dropBeforeProcessingLeavesNothingBehind() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/pg/admin/faults/HOLD")
                .contentType(MediaType.APPLICATION_JSON).content("{\"noResponse\":true,\"dropBeforeProcessing\":true}"));

        signedPost("/pg/holds", holdJson("P7-HOLD-1", 7, 39000)).andExpect(status().isServiceUnavailable());

        faults.reset();
        signedPost("/pg/inquire", inquireJson("P7-HOLD-1")).andExpect(jsonPath("$.status").value("NONE"));
        getJson("/pg/admin/ledger?type=HOLD").andExpect(jsonPath("$.entries[0].result").value("NO_PROCESS"));
    }

    @Test
    void faultAdminApiTogglesPresetsPerType() throws Exception {
        mvc.perform(post("/pg/admin/faults/preset/slow?types=CAPTURE,RELEASE")).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.type=='CAPTURE')].label").value("느림 3초"))
                .andExpect(jsonPath("$[?(@.type=='HOLD')].label").value("정상"));
        mvc.perform(post("/pg/admin/faults/preset/drop")).andExpect(jsonPath("$[?(@.type=='INQUIRE')].label").value("끊김"));
        mvc.perform(post("/pg/admin/faults/reset")).andExpect(jsonPath("$[?(@.type=='INQUIRE')].label").value("정상"));
        mvc.perform(post("/pg/admin/faults/preset/unknown")).andExpect(status().isBadRequest());
    }

    @Test
    void panelPageRendersWithStateBadges() throws Exception {
        faults.applyPreset(com.fakepay.fault.FaultPreset.FAIL30, List.of(com.fakepay.domain.OpType.RELEASE));
        getJson("/admin/faults").andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("실패 30%")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("장애 주입 중")));
    }
}
