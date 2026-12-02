package com.fakepay.fault;

public enum FaultPreset {
    NORMAL("정상", FaultConfig.NORMAL),
    SLOW("느림 3초", new FaultConfig(3, 0, false, false)),
    DROP("끊김", new FaultConfig(0, 0, true, false)),
    FAIL30("실패 30%", new FaultConfig(0, 30, false, false));

    private final String label;
    private final FaultConfig config;

    FaultPreset(String label, FaultConfig config) {
        this.label = label;
        this.config = config;
    }

    public String label() {
        return label;
    }

    public FaultConfig config() {
        return config;
    }
}
