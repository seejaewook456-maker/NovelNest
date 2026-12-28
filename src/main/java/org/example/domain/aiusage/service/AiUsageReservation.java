package org.example.domain.aiusage.service;

import lombok.Getter;
import org.example.domain.aiusage.enums.AiFeatureType;
import org.example.domain.aiusage.enums.AiUsagePolicyType;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicBoolean;

// AiUsageService.reserve()가 돌려주는 "이용권 1회 예약" 영수증.
// 예약 시점의 날짜(usageDate)를 함께 들고 있어, 요청 처리 중 자정이 지나도
// 해제는 실제로 증가시켰던 날짜의 행에 대해 이뤄진다.
// released 플래그로 같은 예약을 두 번 해제하는 일(중복 복구)을 막는다.
@Getter
public class AiUsageReservation {

    private final Long userId;
    private final AiFeatureType featureType;
    private final LocalDate usageDate;
    private final AiUsagePolicyType policy; // 예약 시점에 적용된 정책(로그 집계용)
    private final AtomicBoolean released = new AtomicBoolean(false);

    AiUsageReservation(Long userId, AiFeatureType featureType, LocalDate usageDate, AiUsagePolicyType policy) {
        this.userId = userId;
        this.featureType = featureType;
        this.usageDate = usageDate;
        this.policy = policy;
    }

    // 처음 호출될 때만 true — 이후 호출은 false(이미 해제 처리됨)
    boolean markReleased() {
        return released.compareAndSet(false, true);
    }

    public boolean isReleased() {
        return released.get();
    }
}
