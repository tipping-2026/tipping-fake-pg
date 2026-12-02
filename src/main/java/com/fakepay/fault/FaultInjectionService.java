package com.fakepay.fault;

import com.fakepay.config.PgProperties;
import com.fakepay.domain.OpType;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Service;

/** P-02 장애 주입 상태. 요청 종류(HOLD/CAPTURE/RELEASE/INQUIRE)마다 따로 둔다. 재시작하면 정상으로 돌아온다. */
@Service
public class FaultInjectionService {

    private final Map<OpType, FaultConfig> configs = new EnumMap<>(OpType.class);
    private final long hangMs;

    public FaultInjectionService(PgProperties props) {
        this.hangMs = props.hangSeconds() * 1000L;
        reset();
    }

    public synchronized Map<OpType, FaultConfig> snapshot() {
        return new EnumMap<>(configs);
    }

    public synchronized FaultConfig get(OpType type) {
        return configs.get(type);
    }

    public synchronized void set(OpType type, FaultConfig config) {
        if (config.delaySeconds() < 0 || config.delaySeconds() > 120) {
            throw new IllegalArgumentException("delaySeconds는 0~120");
        }
        if (config.failureRatePercent() < 0 || config.failureRatePercent() > 100) {
            throw new IllegalArgumentException("failureRatePercent는 0~100");
        }
        configs.put(type, config);
    }

    public synchronized void applyPreset(FaultPreset preset, Iterable<OpType> types) {
        for (OpType type : types) {
            configs.put(type, preset.config());
        }
    }

    public synchronized void reset() {
        for (OpType type : OpType.values()) {
            configs.put(type, FaultConfig.NORMAL);
        }
    }

    /** 요청이 들어올 때 한 번 부른다. 실패율은 여기서 추첨한다. */
    public InjectionPlan plan(OpType type) {
        FaultConfig cfg = get(type);
        if (cfg.isNormal()) {
            return InjectionPlan.NONE;
        }
        boolean fail = cfg.failureRatePercent() > 0 && ThreadLocalRandom.current().nextInt(100) < cfg.failureRatePercent();
        return new InjectionPlan(Math.round(cfg.delaySeconds() * 1000), fail, cfg.noResponse(),
                cfg.noResponse() && cfg.dropBeforeProcessing());
    }

    /** 처리(원장 반영)가 끝난 뒤 응답을 늦추거나 붙잡는다. "응답 없음"이면 붙잡은 뒤 NoResponseException. */
    public void applyResponseFault(InjectionPlan plan) {
        if (plan.noResponse()) {
            sleep(hangMs);
            throw new NoResponseException();
        }
        if (plan.delayMs() > 0) {
            sleep(plan.delayMs());
        }
    }

    /** 헬스 체크용: 보류 장애(응답 없음, 실패율 100%, 지연 2초 이상)가 켜져 있나. */
    public boolean holdDown() {
        FaultConfig cfg = get(OpType.HOLD);
        return cfg.noResponse() || cfg.failureRatePercent() >= 100 || cfg.delaySeconds() >= 2;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
