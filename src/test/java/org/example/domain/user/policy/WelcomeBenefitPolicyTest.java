package org.example.domain.user.policy;

import org.example.domain.user.entity.Provider;
import org.example.domain.user.entity.User;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

// 혜택 기간 날짜 계산 — 모든 시각은 KST로 입력하고, 서버 시간대가 다른 환경을 재현하려고 Clock은 UTC로 둔다.
class WelcomeBenefitPolicyTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @ParameterizedTest
    @CsvSource({
            "2026-12-28T16:00:00,2027-01-27", // 연말
            "2027-01-01T10:00:00,2027-01-31",
            "2027-01-10T23:00:00,2027-02-09",
            "2027-01-31T12:00:00,2027-03-02", // 월말
            "2027-02-01T12:00:00,2027-03-03",
            "2028-02-01T12:00:00,2028-03-02", // 윤년
            "2027-01-10T23:59:59,2027-02-09", // 자정 직전
            "2027-01-11T00:00:00,2027-02-10", // 자정 직후(UTC로는 아직 전날)
    })
    void 가입일을_포함한_30일이_적용되고_종료_시각부터_해제된다(LocalDateTime joinedAt, java.time.LocalDate expiresOn) {
        WelcomeBenefitPolicy policy = new WelcomeBenefitPolicy(
                Clock.fixed(joinedAt.atZone(SEOUL).toInstant(), ZoneOffset.UTC));
        User user = User.builder().email("a@example.com").nickname("작가").provider(Provider.LOCAL).build();

        policy.grant(user);

        LocalDateTime expiresAt = expiresOn.atStartOfDay();
        assertThat(user.getWelcomeBenefitStartedAt()).isEqualTo(joinedAt);
        assertThat(user.getWelcomeBenefitExpiresAt()).isEqualTo(expiresAt);

        assertThat(policy.isActive(user, policy.nowInSeoul())).isTrue();
        assertThat(policy.remainingDays(user, joinedAt)).isEqualTo(30);
        assertThat(policy.remainingDays(user, joinedAt.toLocalDate().plusDays(1).atStartOfDay())).isEqualTo(29);
        assertThat(policy.isActive(user, expiresAt.minusSeconds(1))).isTrue();
        assertThat(policy.remainingDays(user, expiresAt.minusSeconds(1))).isEqualTo(1);
        assertThat(policy.isActive(user, expiresAt)).isFalse();
        assertThat(policy.remainingDays(user, expiresAt)).isZero();
        assertThat(policy.remainingDays(user, expiresAt.plusYears(1))).isZero();
        assertThat(policy.isActive(user, joinedAt.minusSeconds(1))).isFalse();
    }
}
