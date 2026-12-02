package com.fakepay.pg;

import com.fakepay.domain.OpType;
import com.fakepay.fault.FaultInjectionService;
import com.fakepay.fault.InjectionPlan;
import com.fakepay.pg.PgCommands.CaptureCommand;
import com.fakepay.pg.PgCommands.HoldCommand;
import com.fakepay.pg.PgCommands.ReleaseCommand;
import com.fakepay.sign.HmacSigner;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Map;
import java.util.function.Function;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 서버 간 API(계약 6절). 모두 X-Signature(HMAC-SHA256, 받은 바이트 그대로) 필수. */
@RestController
@RequestMapping("/pg")
public class PgApiController {

    public static final String SIG_HEADER = "X-Signature";
    public static final String SOURCE = "API";

    private final PgService pg;
    private final FaultInjectionService faults;
    private final HmacSigner signer;
    private final ObjectMapper mapper;

    public PgApiController(PgService pg, FaultInjectionService faults, HmacSigner signer, ObjectMapper mapper) {
        this.pg = pg;
        this.faults = faults;
        this.signer = signer;
        this.mapper = mapper;
    }

    @PostMapping(value = "/holds", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> hold(@RequestBody(required = false) byte[] body,
                                       @RequestHeader(value = SIG_HEADER, required = false) String sig) {
        JsonNode n = verified(body, sig);
        String methodCode = text(n, "methodCode");
        if (!PaymentMethods.isSupported(methodCode)) {
            throw new BadRequestException("지원하지 않는 methodCode: " + methodCode);
        }
        HoldCommand c = new HoldCommand(text(n, "idempotencyKey"), positive(n, "participationId"),
                positive(n, "amount"), methodCode, null, null);
        return run(OpType.HOLD, plan -> pg.hold(c, plan, SOURCE));
    }

    @PostMapping(value = "/captures", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> capture(@RequestBody(required = false) byte[] body,
                                          @RequestHeader(value = SIG_HEADER, required = false) String sig) {
        JsonNode n = verified(body, sig);
        CaptureCommand c = new CaptureCommand(text(n, "idempotencyKey"), text(n, "holdIdempotencyKey"),
                positive(n, "amount"));
        return run(OpType.CAPTURE, plan -> pg.capture(c, plan, SOURCE));
    }

    @PostMapping(value = "/releases", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> release(@RequestBody(required = false) byte[] body,
                                          @RequestHeader(value = SIG_HEADER, required = false) String sig) {
        JsonNode n = verified(body, sig);
        ReleaseCommand c = new ReleaseCommand(text(n, "idempotencyKey"), text(n, "holdIdempotencyKey"));
        return run(OpType.RELEASE, plan -> pg.release(c, plan, SOURCE));
    }

    @PostMapping(value = "/inquire", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Object> inquire(@RequestBody(required = false) byte[] body,
                                          @RequestHeader(value = SIG_HEADER, required = false) String sig) {
        JsonNode n = verified(body, sig);
        String key = text(n, "idempotencyKey");
        return run(OpType.INQUIRE, plan -> pg.inquire(key, plan, SOURCE));
    }

    /** 계약 6.6. 보류 장애(응답 없음·실패율 100%·지연 2초 이상)가 켜져 있으면 503. */
    @GetMapping(value = "/health", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, String>> health() {
        if (faults.holdDown()) {
            return ResponseEntity.status(503).body(Map.of("status", "DOWN"));
        }
        return ResponseEntity.ok(Map.of("status", "UP"));
    }

    // ------------------------------------------------------------------

    /** 장애 주입 계획을 세우고, 처리한 뒤, 응답 장애(지연·끊김)를 적용한다. */
    private ResponseEntity<Object> run(OpType type, Function<InjectionPlan, PgOutcome> fn) {
        InjectionPlan plan = faults.plan(type);
        PgOutcome out = fn.apply(plan);
        faults.applyResponseFault(plan);
        return ResponseEntity.status(out.httpStatus()).body(out.body());
    }

    private JsonNode verified(byte[] body, String sig) {
        byte[] bytes = body == null ? new byte[0] : body;
        if (!signer.verify(bytes, sig)) {
            throw new UnauthorizedException();
        }
        try {
            JsonNode n = mapper.readTree(bytes);
            if (n == null || !n.isObject()) {
                throw new BadRequestException("JSON 객체 본문이 필요해요");
            }
            return n;
        } catch (IOException e) {
            throw new BadRequestException("JSON 형식이 올바르지 않아요");
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || !v.isTextual() || v.asText().isBlank() || v.asText().length() > 100) {
            throw new BadRequestException(field + " 누락 또는 형식 오류");
        }
        return v.asText();
    }

    private static long positive(JsonNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || !v.isIntegralNumber() || !v.canConvertToLong() || v.asLong() <= 0) {
            throw new BadRequestException(field + "는 양의 정수여야 해요");
        }
        return v.asLong();
    }
}
