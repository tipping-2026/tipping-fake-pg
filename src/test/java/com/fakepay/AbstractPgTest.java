package com.fakepay;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fakepay.fault.FaultInjectionService;
import com.fakepay.pg.PgService;
import com.fakepay.sign.HmacSigner;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
abstract class AbstractPgTest {

    static final String SECRET = "test-shared-secret";
    static final CallbackReceiver RECEIVER = CallbackReceiver.start();

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("pg.callback-url", RECEIVER::url);
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    PgService pg;
    @Autowired
    FaultInjectionService faults;

    @BeforeEach
    void cleanState() {
        pg.resetLedger();
        faults.reset();
        RECEIVER.reset();
    }

    ResultActions signedPost(String path, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .header("X-Signature", HmacSigner.hmacHex(SECRET, body)).content(body));
    }

    ResultActions getJson(String path) throws Exception {
        return mvc.perform(get(path));
    }

    static String holdJson(String key, long participationId, long amount) {
        return """
                {"idempotencyKey":"%s","participationId":%d,"amount":%d,"methodCode":"CARD"}"""
                .formatted(key, participationId, amount);
    }

    static String captureJson(String key, String holdKey, long amount) {
        return """
                {"idempotencyKey":"%s","holdIdempotencyKey":"%s","amount":%d}""".formatted(key, holdKey, amount);
    }

    static String releaseJson(String key, String holdKey) {
        return """
                {"idempotencyKey":"%s","holdIdempotencyKey":"%s"}""".formatted(key, holdKey);
    }

    static String inquireJson(String key) {
        return """
                {"idempotencyKey":"%s"}""".formatted(key);
    }
}
