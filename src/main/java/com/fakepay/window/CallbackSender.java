package com.fakepay.window;

import com.fakepay.config.PgProperties;
import com.fakepay.pg.PgService;
import com.fakepay.sign.HmacSigner;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 티핑으로 보내는 서버 간 콜백(계약 5.1). 첫 전송은 호출한 쪽에서 바로(브라우저 이동보다 먼저) 하고,
 * 200이 아니거나 제한 시간(3초)을 넘기면 1·2·4·8·16초 뒤에 최대 5번 다시 보낸다. 재전송은 같은 본문·같은 서명이다.
 * 재전송 일정은 메모리에만 있어서 PG 앱이 재시작되면 사라진다(티핑이 5초 안에 콜백이 안 오면 직접 조회한다).
 */
@Component
public class CallbackSender {

    private static final Logger log = LoggerFactory.getLogger(CallbackSender.class);

    private final PgProperties props;
    private final HmacSigner signer;
    private final ObjectMapper mapper;
    private final PgService pg;
    private final HttpClient client;
    private final ScheduledExecutorService retryExecutor = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "pg-callback-retry");
        t.setDaemon(true);
        return t;
    });

    public CallbackSender(PgProperties props, HmacSigner signer, ObjectMapper mapper, PgService pg) {
        this.props = props;
        this.signer = signer;
        this.mapper = mapper;
        this.pg = pg;
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(props.callback().timeoutMs()))
                .build();
    }

    /** 첫 전송은 이 호출 안에서 끝내고, 실패하면 재전송을 예약한다. 첫 전송 성공 여부를 돌려준다. */
    public boolean send(CallbackPayload payload) {
        byte[] body;
        try {
            body = mapper.writeValueAsBytes(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        String signature = signer.sign(body);
        boolean ok = attempt(payload.idempotencyKey(), body, signature, 1);
        if (!ok) {
            scheduleRetry(payload.idempotencyKey(), body, signature, 1);
        }
        return ok;
    }

    private void scheduleRetry(String key, byte[] body, String signature, int attemptsDone) {
        List<Long> delays = props.callback().retryDelaysMs();
        int retryIndex = attemptsDone - 1;
        if (retryIndex >= delays.size()) {
            log.warn("callback gave up key={} attempts={}", key, attemptsDone);
            return;
        }
        retryExecutor.schedule(() -> {
            int attemptNo = attemptsDone + 1;
            if (!attempt(key, body, signature, attemptNo)) {
                scheduleRetry(key, body, signature, attemptNo);
            }
        }, delays.get(retryIndex), TimeUnit.MILLISECONDS);
    }

    private boolean attempt(String key, byte[] body, String signature, int attemptNo) {
        boolean delivered = false;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(props.callbackUrl()))
                    .timeout(Duration.ofMillis(props.callback().timeoutMs()))
                    .header("Content-Type", "application/json")
                    .header("X-Signature", signature)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            HttpResponse<Void> res = client.send(req, HttpResponse.BodyHandlers.discarding());
            delivered = res.statusCode() == 200;
            if (!delivered) {
                log.warn("callback key={} attempt={} status={}", key, attemptNo, res.statusCode());
            }
        } catch (IOException e) {
            log.warn("callback key={} attempt={} failed: {}", key, attemptNo, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            pg.recordCallback(key, attemptNo, delivered);
        } catch (RuntimeException e) {
            log.warn("callback record failed key={}: {}", key, e.toString());
        }
        return delivered;
    }

    @PreDestroy
    void shutdown() {
        retryExecutor.shutdownNow();
    }
}
