package org.example.global.ai.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.domain.airatelimit.service.AiRateLimitService;
import org.example.domain.aiusage.enums.AiFeatureType;
import org.example.domain.aiusage.service.AiUsageReservation;
import org.example.domain.aiusage.service.AiUsageService;
import org.example.global.ai.exception.AiExtractionFailedException;
import org.example.global.ai.exception.AiExtractionFailure;
import org.example.global.exception.BusinessException;
import org.example.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

// AI 추출 실행기의 이용권 예약/확정/해제 흐름과 실패 변환을 검증한다(OpenAI는 호출하지 않음).
@ExtendWith(MockitoExtension.class)
class AiExtractionExecutorTest {

    @Mock private AiRateLimitService aiRateLimitService;
    @Mock private AiUsageService aiUsageService;

    private AiExtractionExecutor executor;
    private AiUsageReservation reservation;

    private static final Long USER_ID = 1L;
    private static final AiFeatureType FEATURE = AiFeatureType.CHARACTER_EXTRACTION;

    @BeforeEach
    void setUp() {
        executor = new AiExtractionExecutor(aiRateLimitService, aiUsageService);
        reservation = mock(AiUsageReservation.class);
    }

    private <T> T run(java.util.function.Supplier<T> work) {
        return executor.execute(FEATURE, USER_ID, 10L, 100L, work);
    }

    @Test
    void 성공하면_예약이_확정되고_해제하지_않는다() {
        given(aiUsageService.reserve(USER_ID, FEATURE)).willReturn(reservation);

        String result = run(() -> "결과");

        assertThat(result).isEqualTo("결과");
        verify(aiRateLimitService).checkAndRecord(USER_ID);
        verify(aiUsageService).reserve(USER_ID, FEATURE);
        verify(aiUsageService, never()).release(any());
    }

    @Test
    void 파싱_실패시_이용권을_해제하고_복구_여부를_담아_안전한_예외로_바꾼다() {
        given(aiUsageService.reserve(USER_ID, FEATURE)).willReturn(reservation);
        given(aiUsageService.release(reservation)).willReturn(true);

        assertThatThrownBy(() -> run(() -> {
            throw AiExtractionFailure.fromParseException(new RuntimeException("원문 포함 메시지"));
        }))
                .isInstanceOf(AiExtractionFailedException.class)
                .satisfies(e -> {
                    AiExtractionFailedException ex = (AiExtractionFailedException) e;
                    assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.AI_RESPONSE_PARSE_FAILED);
                    assertThat(ex.isUsageRestored()).isTrue();
                    assertThat(ex.getMessage()).doesNotContain("원문");
                });
        verify(aiUsageService, times(1)).release(reservation);
    }

    @Test
    void AI_호출_실패시에도_이용권을_해제한다() {
        given(aiUsageService.reserve(USER_ID, FEATURE)).willReturn(reservation);
        given(aiUsageService.release(reservation)).willReturn(true);

        assertThatThrownBy(() -> run(() -> {
            throw AiExtractionFailure.aiCallFailed(new IllegalArgumentException("Read timed out"));
        }))
                .isInstanceOf(AiExtractionFailedException.class)
                .satisfies(e -> assertThat(((AiExtractionFailedException) e).getErrorCode())
                        .isEqualTo(ErrorCode.AI_REQUEST_FAILED));
        verify(aiUsageService).release(reservation);
    }

    @Test
    void 해제가_실패하면_미차감으로_안내하지_않는다() {
        given(aiUsageService.reserve(USER_ID, FEATURE)).willReturn(reservation);
        willThrow(new RuntimeException("DB down")).given(aiUsageService).release(reservation);

        assertThatThrownBy(() -> run(() -> {
            throw AiExtractionFailure.emptyResponse();
        }))
                .isInstanceOf(AiExtractionFailedException.class)
                .satisfies(e -> assertThat(((AiExtractionFailedException) e).isUsageRestored()).isFalse());
    }

    @Test
    void 예상하지_못한_서버_오류도_이용권을_해제하고_원래_예외를_던진다() {
        given(aiUsageService.reserve(USER_ID, FEATURE)).willReturn(reservation);
        IllegalStateException boom = new IllegalStateException("후처리 오류");

        assertThatThrownBy(() -> run(() -> {
            throw boom;
        })).isSameAs(boom);
        verify(aiUsageService).release(reservation);
    }

    @Test
    void 분당_제한에_걸리면_이용권을_예약하지_않는다() {
        willThrow(new BusinessException(ErrorCode.AI_RATE_LIMIT_EXCEEDED)).given(aiRateLimitService).checkAndRecord(USER_ID);

        assertThatThrownBy(() -> run(() -> "결과")).isInstanceOf(BusinessException.class);
        verify(aiUsageService, never()).reserve(any(), any());
    }

    @Test
    void 이용권이_부족하면_AI_작업을_실행하지_않고_해제도_하지_않는다() {
        given(aiUsageService.reserve(USER_ID, FEATURE))
                .willThrow(new BusinessException(ErrorCode.AI_DAILY_FEATURE_LIMIT_EXCEEDED));
        boolean[] executed = {false};

        assertThatThrownBy(() -> run(() -> executed[0] = true))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.AI_DAILY_FEATURE_LIMIT_EXCEEDED));
        assertThat(executed[0]).isFalse();
        verify(aiUsageService, never()).release(any());
    }

    @Test
    void 같은_회차의_같은_추출이_진행_중이면_중복_요청은_이용권을_건드리지_않고_거절된다() throws Exception {
        given(aiUsageService.reserve(USER_ID, FEATURE)).willReturn(reservation);
        CountDownLatch workStarted = new CountDownLatch(1);
        CountDownLatch finishWork = new CountDownLatch(1);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<String> first = pool.submit(() -> run(() -> {
            workStarted.countDown();
            try {
                finishWork.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "첫 요청";
        }));
        assertThat(workStarted.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> run(() -> "중복 요청"))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.AI_EXTRACTION_IN_PROGRESS));

        finishWork.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("첫 요청");
        pool.shutdown();
        // 중복 요청은 분당 제한 기록·예약 모두 하지 않았다(첫 요청의 1회만)
        verify(aiRateLimitService, times(1)).checkAndRecord(USER_ID);
        verify(aiUsageService, times(1)).reserve(USER_ID, FEATURE);
    }

    @Test
    void 실패한_뒤에는_같은_추출을_다시_실행할_수_있다() {
        given(aiUsageService.reserve(USER_ID, FEATURE)).willReturn(reservation);
        given(aiUsageService.release(reservation)).willReturn(true);

        assertThatThrownBy(() -> run(() -> {
            throw AiExtractionFailure.emptyResponse();
        })).isInstanceOf(AiExtractionFailedException.class);

        assertThat(run(() -> "재실행 성공")).isEqualTo("재실행 성공");
        verify(aiUsageService, times(2)).reserve(USER_ID, FEATURE);
        verify(aiUsageService, times(1)).release(reservation);
    }

    @Test
    void 다른_회차의_추출은_동시에_실행할_수_있다() {
        given(aiUsageService.reserve(USER_ID, FEATURE)).willReturn(reservation);

        String nested = executor.execute(FEATURE, USER_ID, 10L, 100L,
                () -> executor.execute(FEATURE, USER_ID, 10L, 101L, () -> "다른 회차"));

        assertThat(nested).isEqualTo("다른 회차");
    }

    @Test
    void 파싱_예외_분류에는_메시지_원문이_포함되지_않는다() {
        Exception e = catchException(() -> new ObjectMapper().readValue("[{\"name\":\"비밀 원고 내용", List.class));

        AiExtractionFailure failure = AiExtractionFailure.fromParseException(e);
        assertThat(failure.getReason()).isEqualTo(AiExtractionFailure.TRUNCATED_JSON);
        assertThat(failure.getSafeDetail()).doesNotContain("비밀");
        assertThat(failure.getMessage()).doesNotContain("비밀");
    }
}
