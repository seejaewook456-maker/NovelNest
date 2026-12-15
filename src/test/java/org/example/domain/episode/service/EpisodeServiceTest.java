package org.example.domain.episode.service;

import org.example.domain.conflictdetection.repository.ConflictDetectionResultRepository;
import org.example.domain.episode.dto.EpisodeBriefResponseDto;
import org.example.domain.episode.dto.EpisodeListItemResponseDto;
import org.example.domain.episode.repository.EpisodeRepository;
import org.example.domain.episodecharacter.repository.EpisodeCharacterRepository;
import org.example.domain.episodesummary.repository.EpisodeSummaryRepository;
import org.example.domain.episodeworldsetting.repository.EpisodeWorldSettingRepository;
import org.example.domain.novel.entity.Novel;
import org.example.domain.novel.repository.NovelRepository;
import org.example.domain.user.entity.Provider;
import org.example.domain.user.entity.User;
import org.example.domain.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.example.global.common.PageResponseDto;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// 회차 목록 조회(EpisodeService.getEpisodePage / getEpisodeBriefs)의 권한 검증·파라미터 검증·
// Repository 위임을 검증한다. 실제 SQL(LIMIT/OFFSET, 본문 컬럼 제외)은 EpisodeRepositoryTest에서 검증한다.
// createEpisode/getEpisode/updateEpisode/deleteEpisode 등 기존 메서드는 이번 작업 범위가 아니므로
// 별도로 다루지 않는다(기존에도 테스트가 없던 영역).
@ExtendWith(MockitoExtension.class)
class EpisodeServiceTest {

    @Mock
    private EpisodeRepository episodeRepository;
    @Mock
    private EpisodeCharacterRepository episodeCharacterRepository;
    @Mock
    private EpisodeWorldSettingRepository episodeWorldSettingRepository;
    @Mock
    private EpisodeSummaryRepository episodeSummaryRepository;
    @Mock
    private ConflictDetectionResultRepository conflictDetectionResultRepository;
    @Mock
    private NovelRepository novelRepository;
    @Mock
    private UserRepository userRepository;

    private EpisodeService episodeService;

    private static final String EMAIL = "writer@example.com";
    private static final String OTHER_EMAIL = "other@example.com";

    private User owner;
    private User other;
    private Novel novel;

    @BeforeEach
    void setUp() {
        episodeService = new EpisodeService(
                episodeRepository,
                episodeCharacterRepository,
                episodeWorldSettingRepository,
                episodeSummaryRepository,
                conflictDetectionResultRepository,
                novelRepository,
                userRepository
        );

        owner = User.builder().email(EMAIL).password("encoded").nickname("작가").provider(Provider.LOCAL).build();
        ReflectionTestUtils.setField(owner, "id", 1L);

        other = User.builder().email(OTHER_EMAIL).password("encoded").nickname("남").provider(Provider.LOCAL).build();
        ReflectionTestUtils.setField(other, "id", 2L);

        novel = Novel.builder().user(owner).title("테스트 작품").genre("판타지").description("설명").build();
        ReflectionTestUtils.setField(novel, "id", 10L);
    }

    private void givenOwnerAndNovel() {
        given(userRepository.findByEmailAndDeletedAtIsNull(EMAIL)).willReturn(Optional.of(owner));
        given(novelRepository.findById(10L)).willReturn(Optional.of(novel));
    }

    private Novel otherUsersNovel() {
        Novel otherNovel = Novel.builder().user(other).title("남의 작품").genre("로맨스").description("설명").build();
        ReflectionTestUtils.setField(otherNovel, "id", 20L);
        return otherNovel;
    }

    // ── 이전 회차 목록 ──────────────────────────────────────────────

    @Test
    void 이전_회차_목록은_본문_없이_번호와_제목만_반환한다() {
        givenOwnerAndNovel();
        given(episodeRepository.findBriefsByNovel(novel)).willReturn(List.of(
                new EpisodeBriefResponseDto(100L, 1, "1화 제목"),
                new EpisodeBriefResponseDto(101L, 2, "2화 제목")));

        List<EpisodeBriefResponseDto> result = episodeService.getEpisodeBriefs(EMAIL, 10L, null);

        assertThat(result).extracting(EpisodeBriefResponseDto::getEpisodeNumber).containsExactly(1, 2);
        assertThat(result).extracting(EpisodeBriefResponseDto::getTitle).containsExactly("1화 제목", "2화 제목");
        // 본문을 읽는 Entity 전체 조회 메서드는 쓰지 않는다
        verify(episodeRepository, never()).findAllByNovelOrderByEpisodeNumberAsc(any());
    }

    @Test
    void 기준_회차_번호가_있으면_그보다_앞선_회차만_조회한다() {
        givenOwnerAndNovel();
        given(episodeRepository.findBriefsByNovelBefore(novel, 120)).willReturn(List.of(
                new EpisodeBriefResponseDto(100L, 1, "1화"),
                new EpisodeBriefResponseDto(150L, 119, "119화")));

        List<EpisodeBriefResponseDto> result = episodeService.getEpisodeBriefs(EMAIL, 10L, 120);

        assertThat(result).extracting(EpisodeBriefResponseDto::getEpisodeNumber).containsExactly(1, 119);
        verify(episodeRepository, never()).findBriefsByNovel(any());
    }

    @Test
    void 기준_회차_번호가_1_미만이면_예외가_발생한다() {
        assertThatThrownBy(() -> episodeService.getEpisodeBriefs(EMAIL, 10L, 0))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(episodeRepository);
    }

    @Test
    void 다른_사용자의_작품_이전_회차_목록에는_접근할_수_없다() {
        given(userRepository.findByEmailAndDeletedAtIsNull(EMAIL)).willReturn(Optional.of(owner));
        given(novelRepository.findById(20L)).willReturn(Optional.of(otherUsersNovel()));

        assertThatThrownBy(() -> episodeService.getEpisodeBriefs(EMAIL, 20L, null))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("권한이 없습니다");
        verifyNoInteractions(episodeRepository);
    }

    // ── 회차 관리 목록(페이지 조회) ────────────────────────────────────

    @Test
    void 페이지_조회는_요청한_page와_size를_DB_쿼리에_전달하고_메타데이터를_반환한다() {
        givenOwnerAndNovel();
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 12, 0);
        List<EpisodeListItemResponseDto> content = List.of(
                new EpisodeListItemResponseDto(9L, 9, "9화", now, now));
        // 회차 9개, size 8 → 두 번째 페이지(page=1)에는 1개만 남는다
        given(episodeRepository.findListItemsByNovel(novel, PageRequest.of(1, 8)))
                .willReturn(new PageImpl<>(content, PageRequest.of(1, 8), 9));

        PageResponseDto<EpisodeListItemResponseDto> result = episodeService.getEpisodePage(EMAIL, 10L, 1, 8);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getPage()).isEqualTo(1);
        assertThat(result.getSize()).isEqualTo(8);
        assertThat(result.getTotalElements()).isEqualTo(9);
        assertThat(result.getTotalPages()).isEqualTo(2);
        assertThat(result.isFirst()).isFalse();
        assertThat(result.isLast()).isTrue();
    }

    @Test
    void 음수_페이지는_거절한다() {
        assertThatThrownBy(() -> episodeService.getEpisodePage(EMAIL, 10L, -1, 8))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("페이지 번호");
        verifyNoInteractions(episodeRepository, userRepository, novelRepository);
    }

    @Test
    void 페이지_크기가_0이거나_최대값을_넘으면_거절한다() {
        assertThatThrownBy(() -> episodeService.getEpisodePage(EMAIL, 10L, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> episodeService.getEpisodePage(EMAIL, 10L, 0, EpisodeService.MAX_PAGE_SIZE + 1))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(episodeRepository);
    }

    @Test
    void 다른_사용자의_작품_회차_페이지는_조회할_수_없다() {
        given(userRepository.findByEmailAndDeletedAtIsNull(EMAIL)).willReturn(Optional.of(owner));
        given(novelRepository.findById(20L)).willReturn(Optional.of(otherUsersNovel()));

        assertThatThrownBy(() -> episodeService.getEpisodePage(EMAIL, 20L, 0, 8))
                .isInstanceOf(SecurityException.class);
        verify(episodeRepository, never()).findListItemsByNovel(any(), any());
    }

    @Test
    void 존재하지_않는_작품의_회차_페이지는_예외가_발생한다() {
        given(userRepository.findByEmailAndDeletedAtIsNull(EMAIL)).willReturn(Optional.of(owner));
        given(novelRepository.findById(999L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> episodeService.getEpisodePage(EMAIL, 999L, 0, 8))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("작품을 찾을 수 없습니다");
        verifyNoInteractions(episodeRepository);
    }
}
