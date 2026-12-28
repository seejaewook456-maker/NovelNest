package org.example.domain.episodesummary.service;

import org.example.domain.airatelimit.service.AiRateLimitService;
import org.example.domain.aiusage.enums.AiFeatureType;
import org.example.domain.aiusage.service.AiUsageReservation;
import org.example.domain.aiusage.service.AiUsageService;
import org.example.domain.episode.entity.Episode;
import org.example.domain.episode.repository.EpisodeRepository;
import org.example.domain.episodesummary.entity.EpisodeSummary;
import org.example.domain.episodesummary.repository.EpisodeSummaryRepository;
import org.example.domain.novel.entity.Novel;
import org.example.domain.user.entity.Provider;
import org.example.domain.user.entity.User;
import org.example.domain.user.repository.UserRepository;
import org.example.global.ai.exception.AiExtractionFailedException;
import org.example.global.ai.service.AiExtractionExecutor;
import org.example.global.ai.service.OpenAiService;
import org.example.global.exception.BusinessException;
import org.example.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

// 회차 요약의 이용권 예약/확정/복구 흐름 검증(OpenAI는 호출하지 않음)
@ExtendWith(MockitoExtension.class)
class EpisodeSummaryServiceTest {

    @Mock private EpisodeSummaryRepository episodeSummaryRepository;
    @Mock private EpisodeRepository episodeRepository;
    @Mock private UserRepository userRepository;
    @Mock private OpenAiService openAiService;
    @Mock private AiUsageService aiUsageService;
    @Mock private AiRateLimitService aiRateLimitService;
    @Mock private AiUsageReservation reservation;
    @Mock private PlatformTransactionManager transactionManager;

    private EpisodeSummaryService service;
    private Episode episode;

    private static final String EMAIL = "writer@example.com";

    @BeforeEach
    void setUp() {
        service = new EpisodeSummaryService(episodeSummaryRepository, episodeRepository, userRepository, openAiService,
                new AiExtractionExecutor(aiRateLimitService, aiUsageService), new TransactionTemplate(transactionManager));

        User owner = User.builder().email(EMAIL).nickname("작가").provider(Provider.LOCAL).build();
        ReflectionTestUtils.setField(owner, "id", 1L);
        Novel novel = Novel.builder().user(owner).title("작품").genre("판타지").description("설명").build();
        ReflectionTestUtils.setField(novel, "id", 10L);
        episode = Episode.builder().novel(novel).title("1화").episodeNumber(1).content("본문").build();
        ReflectionTestUtils.setField(episode, "id", 100L);

        given(userRepository.findByEmailAndDeletedAtIsNull(EMAIL)).willReturn(Optional.of(owner));
        given(episodeRepository.findById(100L)).willReturn(Optional.of(episode));
        lenient().when(aiUsageService.reserve(1L, AiFeatureType.EPISODE_SUMMARY)).thenReturn(reservation);
        lenient().when(aiUsageService.release(reservation)).thenReturn(true);
        lenient().when(episodeSummaryRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void 성공하면_요약을_저장하고_이용권_1회가_확정된다() {
        given(openAiService.generateText(anyString(), anyString())).willReturn("요약 결과");

        assertThat(service.generateSummary(EMAIL, 100L).getSummary()).isEqualTo("요약 결과");

        verify(aiUsageService, times(1)).reserve(1L, AiFeatureType.EPISODE_SUMMARY);
        verify(aiUsageService, never()).release(any());
    }

    @Test
    void AI_호출이_실패하거나_빈_응답이면_이용권을_되돌린다() {
        given(openAiService.generateText(anyString(), anyString()))
                .willThrow(new IllegalArgumentException("Read timed out"))
                .willReturn(" ");

        assertThatThrownBy(() -> service.generateSummary(EMAIL, 100L))
                .isInstanceOf(AiExtractionFailedException.class).hasMessageNotContaining("timed out");
        assertThatThrownBy(() -> service.generateSummary(EMAIL, 100L))
                .isInstanceOf(AiExtractionFailedException.class);

        verify(aiUsageService, times(2)).release(reservation);
        verify(episodeSummaryRepository, never()).save(any(EpisodeSummary.class));
    }

    @Test
    void 저장_커밋이_실패해도_이용권을_되돌린다() {
        // 저장 트랜잭션의 commit 단계에서 실패하는 상황 — AI 호출이 시작된 뒤의 커밋만 실패시킨다
        given(openAiService.generateText(anyString(), anyString())).willAnswer(invocation -> {
            willThrow(new DataIntegrityViolationException("commit 실패")).given(transactionManager).commit(any());
            return "요약 결과";
        });

        assertThatThrownBy(() -> service.generateSummary(EMAIL, 100L))
                .isInstanceOf(DataIntegrityViolationException.class);

        verify(aiUsageService, times(1)).release(reservation);
    }

    @Test
    void 이용권이_없으면_AI를_호출하지_않는다() {
        given(aiUsageService.reserve(1L, AiFeatureType.EPISODE_SUMMARY))
                .willThrow(new BusinessException(ErrorCode.AI_DAILY_FEATURE_LIMIT_EXCEEDED));

        assertThatThrownBy(() -> service.generateSummary(EMAIL, 100L)).isInstanceOf(BusinessException.class);

        verify(openAiService, never()).generateText(anyString(), anyString());
        verify(aiUsageService, never()).release(any());
    }
}
