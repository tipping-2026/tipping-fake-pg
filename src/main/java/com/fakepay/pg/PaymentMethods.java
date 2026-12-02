package com.fakepay.pg;

import java.util.Set;

/** 지원하는 결제 수단 코드. 카드(CARD)와 간편결제(EASY). */
public final class PaymentMethods {

    private static final Set<String> SUPPORTED = Set.of("CARD", "EASY");

    private PaymentMethods() {
    }

    public static boolean isSupported(String methodCode) {
        return methodCode != null && SUPPORTED.contains(methodCode);
    }
}
