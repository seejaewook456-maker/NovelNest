package org.example.domain.user.policy;

import lombok.RequiredArgsConstructor;
import org.example.domain.user.entity.User;
import org.example.global.config.ClockConfig;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

// 신규 가입자 혜택 "기간"의 계산과 판단을 전담한다(이용권 개수는 AiUsagePolicyResolver 담당).
//
// - 기간: 가입 당일을 1일 차로 포함한 달력 날짜 30일. 720시간이 아니라 KST 날짜 기준이라,
//   종료 시점이 항상 00:00이 되어 일일 이용권 충전 시점과 일치한다.
// - 종료 시각은 포함하지 않는다: 시작 <= 현재 < 종료 일 때만 혜택 적용.
// - 이메일/Google/Kakao 가입이 모두 grant() 하나를 공유한다.
@Component
@RequiredArgsConstructor
public class WelcomeBenefitPolicy {

    public static final int BENEFIT_DAYS = 30;

    private final Clock clock;

    // 새 User를 저장하기 직전에 호출한다. 이미 혜택 정보가 있으면 User 쪽에서 무시하므로 연장/초기화되지 않는다.
    public void grant(User user) {
        // DB 컬럼(DATETIME(6))의 정밀도에 맞춰 마이크로초 단위로 자른다
        LocalDateTime startedAt = nowInSeoul().truncatedTo(ChronoUnit.MICROS);
        LocalDateTime expiresAt = startedAt.toLocalDate().plusDays(BENEFIT_DAYS).atStartOfDay();
        user.startWelcomeBenefit(startedAt, expiresAt);
    }

    // 서버/DB의 기본 시간대와 무관하게 항상 KST 기준 현재 시각을 돌려준다
    public LocalDateTime nowInSeoul() {
        return ZonedDateTime.now(clock).withZoneSameInstant(ClockConfig.SEOUL_ZONE).toLocalDateTime();
    }

    // 혜택 정보가 없는 계정은 혜택 미적용으로 본다
    public boolean isActive(User user, LocalDateTime nowInSeoul) {
        LocalDateTime startedAt = user.getWelcomeBenefitStartedAt();
        LocalDateTime expiresAt = user.getWelcomeBenefitExpiresAt();
        return startedAt != null && expiresAt != null
                && !nowInSeoul.isBefore(startedAt) && nowInSeoul.isBefore(expiresAt);
    }

    // 오늘을 포함한 남은 일수(시작일 30, 마지막 날 1, 종료 이후 0).
    // isActive와 같은 시각을 받아 계산하므로 "적용 중인데 0일" 같은 불일치가 생기지 않는다.
    public int remainingDays(User user, LocalDateTime nowInSeoul) {
        if (!isActive(user, nowInSeoul)) {
            return 0;
        }
        // 종료 시각은 포함하지 않으므로 1나노초 전이 속한 날짜가 혜택 마지막 날이다
        LocalDateTime lastMoment = user.getWelcomeBenefitExpiresAt().minusNanos(1);
        return (int) ChronoUnit.DAYS.between(nowInSeoul.toLocalDate(), lastMoment.toLocalDate()) + 1;
    }
}
