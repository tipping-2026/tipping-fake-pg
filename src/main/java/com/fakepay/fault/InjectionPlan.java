package com.fakepay.fault;

import java.util.ArrayList;
import java.util.List;

/** 요청 한 건에 실제로 적용할 장애(설정에서 실패 여부를 한 번 추첨한 결과). */
public record InjectionPlan(long delayMs, boolean fail, boolean noResponse, boolean dropBeforeProcessing) {

    public static final InjectionPlan NONE = new InjectionPlan(0, false, false, false);

    /** 처리 전에 끊는 옵션이 켜져 있으면 처리(원장 반영)를 하지 않는다. */
    public boolean skipProcessing() {
        return noResponse && dropBeforeProcessing;
    }

    /** 원장 `injectedFault` 칸 값. 주입이 없으면 null. */
    public String faultLabel() {
        List<String> parts = new ArrayList<>();
        if (fail) {
            parts.add("FAIL");
        }
        if (delayMs > 0) {
            parts.add("DELAY");
        }
        if (noResponse) {
            parts.add(dropBeforeProcessing ? "NO_RESPONSE_BEFORE" : "NO_RESPONSE");
        }
        return parts.isEmpty() ? null : String.join(",", parts);
    }
}
