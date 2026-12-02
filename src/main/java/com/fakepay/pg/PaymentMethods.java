package com.fakepay.pg;

import java.util.Set;

/** 지원하는 결제 수단 코드. 지금은 카드만. */
public final class PaymentMethods {

    private static final Set<String> SUPPORTED = Set.of("CARD");

    private PaymentMethods() {
    }

    public static boolean isSupported(String methodCode) {
        return methodCode != null && SUPPORTED.contains(methodCode);
    }
}
