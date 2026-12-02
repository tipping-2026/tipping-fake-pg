package com.fakepay.fault;

/**
 * 요청 종류 하나의 장애 주입 설정(P-02).
 *
 * @param delaySeconds        응답 지연(초). 처리는 하고 응답만 늦춘다.
 * @param failureRatePercent  요청 실패 비율(0~100). 처리하지 않고 FAIL INJECTED_FAILURE.
 * @param noResponse          응답 없음. 처리는 하고 응답 없이 끊는다.
 * @param dropBeforeProcessing 응답 없음일 때 처리도 하지 않는다(선택 옵션).
 */
public record FaultConfig(double delaySeconds, int failureRatePercent, boolean noResponse,
                          boolean dropBeforeProcessing) {

    public static final FaultConfig NORMAL = new FaultConfig(0, 0, false, false);

    public boolean isNormal() {
        return delaySeconds <= 0 && failureRatePercent <= 0 && !noResponse;
    }

    /** 상태 배지에 보여 줄 짧은 설명. */
    public String label() {
        if (isNormal()) {
            return "정상";
        }
        StringBuilder sb = new StringBuilder();
        if (noResponse) {
            sb.append(dropBeforeProcessing ? "끊김(처리 전)" : "끊김");
        }
        if (failureRatePercent > 0) {
            append(sb, "실패 " + failureRatePercent + "%");
        }
        if (delaySeconds > 0) {
            append(sb, "느림 " + trim(delaySeconds) + "초");
        }
        return sb.toString();
    }

    /** 배지 색: ok(정상) / warn(느림·일부 실패) / danger(끊김·전부 실패). */
    public String severity() {
        if (isNormal()) {
            return "ok";
        }
        if (noResponse || failureRatePercent >= 100) {
            return "danger";
        }
        return "warn";
    }

    private static void append(StringBuilder sb, String s) {
        if (!sb.isEmpty()) {
            sb.append(" · ");
        }
        sb.append(s);
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
