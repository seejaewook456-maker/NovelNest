package org.example.global.ai.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.domain.airatelimit.service.AiRateLimitService;
import org.example.domain.aiusage.enums.AiFeatureType;
import org.example.domain.aiusage.service.AiUsageReservation;
import org.example.domain.aiusage.service.AiUsageService;
import org.example.global.ai.exception.AiExtractionFailedException;
import org.example.global.ai.exception.AiExtractionFailure;
import org.example.global.exception.BusinessException;
import org.example.global.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

// 등장인물 추출 / 세계관 설정 추출이 공통으로 쓰는 "AI 추출 실행기".
// 두 기능의 이용권 처리·실패 처리 흐름을 한 곳에 모아, 기능별 서비스는 AI 호출·파싱·검증(work)만 신경 쓰면 된다.
//
// 실행 순서
//   1) 같은 사용자·기능·회차의 추출이 이미 진행 중이면 거절(중복 클릭·다른 탭 동시 실행 방지)
//   2) 분당 Rate Limit 검사 — 기존 정책 그대로. 실제 AI 요청 시도 기록(남용 방지)이므로 실패해도 되돌리지 않는다.
//   3) 하루 이용권 1회 예약 — 원자적 조건부 UPDATE라 동시 요청에서도 남은 횟수를 넘지 않는다.
//   4) work 실행(OpenAI 호출 → 파싱 → 검증 → 결과 생성)
//   5) 성공: 예약이 그대로 사용량으로 확정된다(정확히 1회 차감).
//      실패: 예약을 해제(복구)하고, 안전한 진단 정보만 로그로 남긴 뒤 사용자용 예외로 바꿔 던진다.
//
// 요약·충돌감지·챗봇은 이 실행기를 쓰지 않으므로 기존 동작(실패해도 복구 안 함)에 영향이 없다.
@Slf4j
@Component
@RequiredArgsConstructor
public class AiExtractionExecutor {

    private final AiRateLimitService aiRateLimitService;
    private final AiUsageService aiUsageService;

    // 현재 처리 중인 추출 요청 키(userId:feature:episodeId).
    // 서버 인스턴스 메모리 기준이다 — 단일 인스턴스 운영에서는 충분하며, 다중 인스턴스로 확장하면
    // 인스턴스 간 중복은 막지 못한다(그 경우에도 이용권 예약 덕분에 남은 횟수를 넘는 일은 없다).
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    public <T> T execute(AiFeatureType feature, Long userId, Long novelId, Long episodeId, Supplier<T> work) {
        String inFlightKey = userId + ":" + feature + ":" + episodeId;
        if (!inFlight.add(inFlightKey)) {
            log.warn("AI extraction already in progress. feature={}, userId={}, novelId={}, episodeId={}",
                    feature, userId, novelId, episodeId);
            throw new BusinessException(ErrorCode.AI_EXTRACTION_IN_PROGRESS);
        }

        // 로그끼리 같은 요청임을 묶어 보기 위한 요청 식별자(로그 전용, 응답에는 포함하지 않음)
        String requestId = UUID.randomUUID().toString().substring(0, 8);
        try {
            aiRateLimitService.checkAndRecord(userId);
            AiUsageReservation reservation = aiUsageService.reserve(userId, feature);
            return runReserved(feature, userId, novelId, episodeId, requestId, reservation, work);
        } finally {
            inFlight.remove(inFlightKey);
        }
    }

    private <T> T runReserved(AiFeatureType feature, Long userId, Long novelId, Long episodeId,
                              String requestId, AiUsageReservation reservation, Supplier<T> work) {
        try {
            T result = work.get();
            log.info("AI extraction succeeded. feature={}, requestId={}, userId={}, novelId={}, episodeId={}, usage=CONSUMED",
                    feature, requestId, userId, novelId, episodeId);
            return result;
        } catch (AiExtractionFailure failure) {
            // 예상된 실패(AI 호출 실패·파싱 실패·검증 실패) — 예외 종류/분류/위치만 기록한다(메시지 원문·AI 응답·본문 미기록)
            boolean restored = releaseSafely(reservation, requestId);
            log.warn("AI extraction failed. feature={}, requestId={}, userId={}, novelId={}, episodeId={}, "
                            + "code={}, reason={}, detail={}, causeType={}, usageRestored={}",
                    feature, requestId, userId, novelId, episodeId,
                    failure.getErrorCode().getCode(), failure.getReason(), failure.getSafeDetail(),
                    failure.getCause() != null ? failure.getCause().getClass().getName() : null, restored);
            throw new AiExtractionFailedException(failure.getErrorCode(), restored);
        } catch (RuntimeException e) {
            // 예상하지 못한 서버 오류 — 이용권은 복구하고, 원래 예외를 그대로 던져 기존 전역 예외 처리(500 + Sentry)에 맡긴다.
            // 전역 핸들러는 사용자에게 고정 문구("서버 오류가 발생했습니다.")만 응답한다.
            boolean restored = releaseSafely(reservation, requestId);
            log.error("AI extraction failed unexpectedly. feature={}, requestId={}, userId={}, novelId={}, episodeId={}, "
                            + "exceptionType={}, usageRestored={}",
                    feature, requestId, userId, novelId, episodeId, e.getClass().getName(), restored);
            throw e;
        }
    }

    // 해제 자체가 실패(DB 장애 등)해도 원래 실패 응답은 정상적으로 나가야 하므로 여기서 예외를 삼키고 false를 돌려준다.
    // 이 경우 이용권 1회가 차감된 채 남으며, 사용자에게 "미차감" 안내를 하지 않는다(usageRestored=false).
    private boolean releaseSafely(AiUsageReservation reservation, String requestId) {
        try {
            return aiUsageService.release(reservation);
        } catch (RuntimeException e) {
            log.error("AI usage release failed. requestId={}, userId={}, feature={}, exceptionType={}",
                    requestId, reservation.getUserId(), reservation.getFeatureType(), e.getClass().getName(), e);
            return false;
        }
    }
}
