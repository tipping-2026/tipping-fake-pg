package com.fakepay.window;

import com.fakepay.domain.OpType;
import com.fakepay.fault.FaultInjectionService;
import com.fakepay.fault.InjectionPlan;
import com.fakepay.pg.PgOutcome;
import com.fakepay.pg.PgResponse;
import com.fakepay.pg.PgService;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;

/** P-01 결제창(계약 4절). 서버 렌더링, 카드 정보는 여기서만 받고 저장하지 않는다. */
@Controller
public class PaymentWindowController {

    static final String SOURCE = "WINDOW";
    private static final DateTimeFormatter OCCURRED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final Pattern EXPIRY = Pattern.compile("^(0[1-9]|1[0-2])\\s*/\\s*\\d{2}$");
    private static final Pattern PHONE = Pattern.compile("^01\\d{8,9}$");
    private static final Pattern EASY_PIN = Pattern.compile("^\\d{6}$");
    private static final Pattern CVC = Pattern.compile("^\\d{3,4}$");

    private final WindowVerifier verifier;
    private final PgService pg;
    private final FaultInjectionService faults;
    private final CallbackSender callbackSender;

    public PaymentWindowController(WindowVerifier verifier, PgService pg, FaultInjectionService faults,
                                   CallbackSender callbackSender) {
        this.verifier = verifier;
        this.pg = pg;
        this.faults = faults;
        this.callbackSender = callbackSender;
    }

    @GetMapping("/pay")
    public ModelAndView form(@RequestParam Map<String, String> q, HttpServletResponse res) throws IOException {
        WindowParams p = verifier.verify(q);
        if (redirectIfDecided(p, res)) {
            return null;
        }
        verifier.requireNotExpired(p);
        return formView(p, null);
    }

    @PostMapping("/pay")
    public ModelAndView submit(@RequestParam Map<String, String> form, HttpServletResponse res) throws IOException {
        WindowParams p = verifier.verify(form);
        if (redirectIfDecided(p, res)) {
            return null;
        }
        verifier.requireNotExpired(p);

        // 수단별 입력 검사. 카드 번호·휴대폰 번호는 거절 규칙(declineFor)에만 쓰고 저장하지 않는다.
        String identifier;
        String error;
        if ("EASY".equals(p.methodCode())) {
            identifier = form.getOrDefault("phone", "").replaceAll("\\D", "");
            error = validateEasy(identifier, form.getOrDefault("easyPin", "").trim());
        } else {
            identifier = form.getOrDefault("cardNumber", "").replaceAll("\\D", "");
            error = validateCard(identifier, form.getOrDefault("cardExpiry", "").trim(),
                    form.getOrDefault("cardCvc", "").trim());
        }
        if (error != null) {
            return formView(p, error);
        }

        String[] decline = declineFor(identifier);
        InjectionPlan plan = faults.plan(OpType.HOLD);
        PgOutcome out = pg.hold(p.toCommand(decline[0], decline[1]), plan, SOURCE);
        if (out.httpStatus() == 409) {
            throw conflict();
        }

        String result = "PENDING";
        if (!out.unprocessed()) {
            PgResponse r = out.body();
            if (!r.replayed()) {
                callbackSender.send(payload(p, r)); // 콜백이 먼저, 브라우저 이동은 그 뒤(계약 4.3)
            }
            if (!plan.noResponse()) {
                faults.applyResponseFault(plan); // 지연만 적용
                result = r.result();
            }
        }
        redirect(res, p, result);
        return null;
    }

    @ExceptionHandler(WindowException.class)
    public ModelAndView onError(WindowException e, HttpServletResponse res) {
        res.setStatus(e.getStatus());
        ModelAndView mav = new ModelAndView("pay-error");
        mav.addObject("failCode", e.getFailCode());
        mav.addObject("message", e.getMessage());
        return mav;
    }

    // ------------------------------------------------------------------

    /** 같은 키의 결과가 이미 있으면(새로고침·뒤로 가기) 새 보류 없이 그 결과로 바로 돌려보낸다(계약 4.3-4). */
    private boolean redirectIfDecided(WindowParams p, HttpServletResponse res) throws IOException {
        Optional<PgOutcome> existing = pg.replayHold(p.toCommand(null, null), SOURCE);
        if (existing.isEmpty()) {
            return false;
        }
        PgOutcome out = existing.get();
        if (out.httpStatus() == 409) {
            throw conflict();
        }
        redirect(res, p, out.body().result());
        return true;
    }

    private static WindowException conflict() {
        return new WindowException(409, "IDEMPOTENCY_CONFLICT", "같은 결제 키로 다른 내용의 요청이 왔어요");
    }

    private ModelAndView formView(WindowParams p, String error) {
        ModelAndView mav = new ModelAndView("pay");
        mav.addObject("p", p);
        mav.addObject("amountValue", p.amountValue());
        mav.addObject("error", error);
        return mav;
    }

    private static String validateCard(String number, String expiry, String cvc) {
        if (number.length() < 12 || number.length() > 19) {
            return "카드 번호를 확인해 주세요";
        }
        if (!EXPIRY.matcher(expiry).matches()) {
            return "유효기간을 MM/YY 형식으로 입력해 주세요";
        }
        if (!CVC.matcher(cvc).matches()) {
            return "CVC를 확인해 주세요";
        }
        return null;
    }

    private static String validateEasy(String phone, String pin) {
        if (!PHONE.matcher(phone).matches()) {
            return "휴대폰 번호를 확인해 주세요";
        }
        if (!EASY_PIN.matcher(pin).matches()) {
            return "간편 비밀번호 6자리를 입력해 주세요";
        }
        return null;
    }

    /** 시험용 규칙(카드 번호 또는 EASY 휴대폰 번호): 0000으로 끝나거나 4000 0000 0000 0002면 거절, 1111로 끝나면 한도 초과. */
    static String[] declineFor(String digits) {
        if (digits.endsWith("0000") || digits.equals("4000000000000002")) {
            return new String[]{"CARD_DECLINED", "카드가 거절됐어요"};
        }
        if (digits.endsWith("1111")) {
            return new String[]{"INSUFFICIENT_FUNDS", "한도를 초과했어요"};
        }
        return new String[]{null, null};
    }

    private static CallbackPayload payload(WindowParams p, PgResponse r) {
        return new CallbackPayload(p.idempotencyKey(), Long.parseLong(p.participationId()), p.amountValue(),
                p.methodCode(), r.result(), r.pgTxId(), r.failCode(), r.message(),
                LocalDateTime.now(ZoneId.of("Asia/Seoul")).format(OCCURRED_AT));
    }

    /** 계약 5.2: `{returnUrl}&result=…&idempotencyKey=…`. returnUrl에 `?`가 없으면 `?`로 잇는다. */
    static String returnLocation(WindowParams p, String result) {
        String sep = p.returnUrl().contains("?") ? "&" : "?";
        return p.returnUrl() + sep + "result=" + result + "&idempotencyKey="
                + URLEncoder.encode(p.idempotencyKey(), StandardCharsets.UTF_8);
    }

    private static void redirect(HttpServletResponse res, WindowParams p, String result) throws IOException {
        res.setStatus(HttpServletResponse.SC_FOUND);
        res.setHeader("Location", returnLocation(p, result));
    }
}
