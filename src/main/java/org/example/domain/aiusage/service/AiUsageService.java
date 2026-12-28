package org.example.domain.aiusage.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.domain.aiusage.dto.AiDailyUsageResponseDto;
import org.example.domain.aiusage.dto.AiUsageDetailDto;
import org.example.domain.aiusage.dto.WelcomeBenefitDto;
import org.example.domain.aiusage.entity.AiDailyUsage;
import org.example.domain.aiusage.enums.AiFeatureType;
import org.example.domain.aiusage.enums.AiUsagePolicyType;
import org.example.domain.aiusage.policy.AiUsagePolicyResolver;
import org.example.domain.aiusage.repository.AiDailyUsageRepository;
import org.example.domain.user.entity.User;
import org.example.domain.user.policy.WelcomeBenefitPolicy;
import org.example.domain.user.repository.UserRepository;
import org.example.global.config.ClockConfig;
import org.example.global.exception.BusinessException;
import org.example.global.exception.ErrorCode;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

// AI 기능 하루 사용량을 예약·복구·조회하는 단일 창구.
// 각 AI 서비스는 AiExtractionExecutor를 통해 reserve()/release()를 사용한다.
// 어떤 정책의 한도를 적용할지는 조회와 예약 모두 AiUsagePolicyResolver가 판단한다.
// 전체 합계 제한은 두지 않고, 기능별 제한만 적용한다.
@Slf4j
@Service
@RequiredArgsConstructor
public class AiUsageService {

    private final AiDailyUsageRepository aiDailyUsageRepository;
    private final AiUsagePolicyResolver policyResolver;
    private final WelcomeBenefitPolicy welcomeBenefitPolicy;
    private final UserRepository userRepository;
    private final AiDailyUsageRowInitializer rowInitializer;

    // ── 예약 → 성공 시 확정 / 실패 시 해제 (AI 기능 5종 공통) ──────────────
    // 원자적 조건부 UPDATE로 1회를 "예약"한다. 차감을 AI 응답 이후로 미루기만 하면
    // 남은 횟수가 1회인 사용자의 동시 요청이 모두 검사를 통과할 수 있으므로, 실행 전에 미리 자리를 잡아 둔다.
    // 성공하면 예약이 그대로 사용량으로 확정되고(추가 작업 없음), 실패하면 release()로 되돌린다.
    // REQUIRES_NEW로 즉시 커밋하므로 OpenAI 응답을 기다리는 동안 사용량 행을 잠그고 있지 않는다.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AiUsageReservation reserve(Long userId, AiFeatureType featureType) {
        // 날짜와 정책을 같은 시각으로 한 번만 정한다 — 자정 직전/직후에도 "어제 날짜 + 오늘 정책"처럼 섞이지 않는다
        LocalDateTime now = welcomeBenefitPolicy.nowInSeoul();
        LocalDate today = now.toLocalDate();
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
        AiUsagePolicyType policy = policyResolver.resolve(user, now);

        incrementOrThrow(userId, featureType, today, policy);
        return new AiUsageReservation(userId, featureType, today, policy);
    }

    // 예약했던 1회를 되돌린다. 실제로 1회가 복구되었으면 true.
    // - 같은 예약을 두 번 해제하지 않는다(중복 복구 방지 — 두 번째 호출은 DB를 건드리지 않음).
    // - "count > 0" 조건부 UPDATE라 카운트가 음수가 되지 않는다.
    // - 예약 당시 날짜(usageDate)의 행을 되돌리므로 처리 중 자정이 지나도 다른 날 사용량을 건드리지 않는다.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean release(AiUsageReservation reservation) {
        if (!reservation.markReleased()) {
            log.warn("AI usage reservation already released. userId={}, feature={}",
                    reservation.getUserId(), reservation.getFeatureType());
            return false;
        }
        int updatedRows = switch (reservation.getFeatureType()) {
            case EPISODE_SUMMARY -> aiDailyUsageRepository.decrementSummaryIfPositive(
                    reservation.getUserId(), reservation.getUsageDate());
            case CONFLICT_DETECTION -> aiDailyUsageRepository.decrementConflictIfPositive(
                    reservation.getUserId(), reservation.getUsageDate());
            case CHARACTER_EXTRACTION -> aiDailyUsageRepository.decrementCharacterIfPositive(
                    reservation.getUserId(), reservation.getUsageDate());
            case WORLDVIEW_EXTRACTION -> aiDailyUsageRepository.decrementWorldviewIfPositive(
                    reservation.getUserId(), reservation.getUsageDate());
            case AI_CHAT -> aiDailyUsageRepository.decrementChatIfPositive(
                    reservation.getUserId(), reservation.getUsageDate());
        };
        return updatedRows == 1;
    }

    // 오늘 행을 보장한 뒤, 제한 이내일 때만 원자적으로 1 증가시킨다. 제한에 도달했으면 예외(카운트 변화 없음).
    private void incrementOrThrow(Long userId, AiFeatureType featureType, LocalDate today, AiUsagePolicyType policy) {
        // 별도 빈(REQUIRES_NEW)에 위임한다. 동시에 다른 요청이 먼저 같은 행을 만들었다면 그쪽 트랜잭션의
        // 고유 제약(user_id, usage_date) 위반으로 예외가 올라오는데, 그 트랜잭션은 이미 종료(롤백)된
        // 뒤이므로 이 메서드(다른 세션)에서 안전하게 무시하고 계속 진행할 수 있다.
        try {
            rowInitializer.ensureRowExists(userId, today);
        } catch (DataIntegrityViolationException e) {
            log.debug("AI daily usage row already created concurrently. userId={}, date={}", userId, today);
        }

        int featureLimit = policyResolver.limitOf(policy, featureType);
        int updatedRows = incrementIfAllowed(featureType, userId, today, featureLimit);
        if (updatedRows == 1) {
            return;
        }

        log.warn("AI daily feature limit exceeded. userId={}, feature={}, policy={}", userId, featureType, policy);
        throw new BusinessException(
                ErrorCode.AI_DAILY_FEATURE_LIMIT_EXCEEDED,
                "오늘의 " + featureType.getLabel() + " 이용권을 모두 사용했습니다. AI 도구 이용권은 매일 00:00에 충전됩니다."
        );
    }

    // 오늘(Asia/Seoul 기준) 기능별 사용 현황 조회 — 조회 자체는 사용 횟수에 포함되지 않는다.
    @Transactional(readOnly = true)
    public AiDailyUsageResponseDto getDailyUsage(String email) {
        User user = findUserByEmail(email);
        LocalDateTime now = welcomeBenefitPolicy.nowInSeoul();
        LocalDate today = now.toLocalDate();
        AiUsagePolicyType policy = policyResolver.resolve(user, now);

        AiDailyUsage usage = aiDailyUsageRepository.findByUserIdAndUsageDate(user.getId(), today).orElse(null);

        return new AiDailyUsageResponseDto(
                today,
                "Asia/Seoul",
                toSeoulOffset(today.plusDays(1).atStartOfDay()),
                policy,
                new WelcomeBenefitDto(
                        welcomeBenefitPolicy.isActive(user, now),
                        toSeoulOffset(user.getWelcomeBenefitStartedAt()),
                        toSeoulOffset(user.getWelcomeBenefitExpiresAt()),
                        welcomeBenefitPolicy.remainingDays(user, now)),
                detail(usage != null ? usage.getSummaryCount() : 0, policy, AiFeatureType.EPISODE_SUMMARY),
                detail(usage != null ? usage.getConflictCount() : 0, policy, AiFeatureType.CONFLICT_DETECTION),
                detail(usage != null ? usage.getCharacterCount() : 0, policy, AiFeatureType.CHARACTER_EXTRACTION),
                detail(usage != null ? usage.getWorldviewCount() : 0, policy, AiFeatureType.WORLDVIEW_EXTRACTION),
                detail(usage != null ? usage.getChatCount() : 0, policy, AiFeatureType.AI_CHAT)
        );
    }

    private AiUsageDetailDto detail(int used, AiUsagePolicyType policy, AiFeatureType featureType) {
        int limit = policyResolver.limitOf(policy, featureType);
        // 정책 변경 당일처럼 이미 새 한도보다 많이 쓴 경우에도 음수가 되지 않게 한다(사용 기록은 그대로 둔다)
        int remaining = Math.max(0, limit - used);
        return new AiUsageDetailDto(used, remaining, limit,
                policyResolver.limitOf(AiUsagePolicyType.BASIC, featureType));
    }

    private OffsetDateTime toSeoulOffset(LocalDateTime seoulTime) {
        return seoulTime == null ? null : seoulTime.atZone(ClockConfig.SEOUL_ZONE).toOffsetDateTime();
    }

    private int incrementIfAllowed(AiFeatureType featureType, Long userId, LocalDate today, int featureLimit) {
        return switch (featureType) {
            case EPISODE_SUMMARY -> aiDailyUsageRepository.incrementSummaryIfAllowed(userId, today, featureLimit);
            case CONFLICT_DETECTION -> aiDailyUsageRepository.incrementConflictIfAllowed(userId, today, featureLimit);
            case CHARACTER_EXTRACTION -> aiDailyUsageRepository.incrementCharacterIfAllowed(userId, today, featureLimit);
            case WORLDVIEW_EXTRACTION -> aiDailyUsageRepository.incrementWorldviewIfAllowed(userId, today, featureLimit);
            case AI_CHAT -> aiDailyUsageRepository.incrementChatIfAllowed(userId, today, featureLimit);
        };
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmailAndDeletedAtIsNull(email)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));
    }
}
