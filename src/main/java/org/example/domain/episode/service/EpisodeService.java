package org.example.domain.episode.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.domain.episode.dto.EpisodeBriefResponseDto;
import org.example.domain.episode.dto.EpisodeCreateRequestDto;
import org.example.domain.episode.dto.EpisodeListItemResponseDto;
import org.example.domain.episode.dto.EpisodeResponseDto;
import org.example.domain.episode.dto.EpisodeUpdateRequestDto;
import org.example.domain.episode.entity.Episode;
import org.example.domain.episode.repository.EpisodeRepository;
import org.example.domain.conflictdetection.repository.ConflictDetectionResultRepository;
import org.example.domain.episodecharacter.repository.EpisodeCharacterRepository;
import org.example.domain.episodesummary.repository.EpisodeSummaryRepository;
import org.example.domain.episodeworldsetting.repository.EpisodeWorldSettingRepository;
import org.example.domain.novel.entity.Novel;
import org.example.domain.novel.repository.NovelRepository;
import org.example.domain.user.entity.User;
import org.example.domain.user.repository.UserRepository;
import org.example.global.common.PageResponseDto;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class EpisodeService {

    // 회차 관리 목록 페이지 크기 — 기본 8개, 과도한 요청을 막기 위해 최대 50개로 제한한다.
    public static final int DEFAULT_PAGE_SIZE = 8;
    public static final int MAX_PAGE_SIZE = 50;

    private final EpisodeRepository episodeRepository;
    private final EpisodeCharacterRepository episodeCharacterRepository;
    private final EpisodeWorldSettingRepository episodeWorldSettingRepository;
    private final EpisodeSummaryRepository episodeSummaryRepository;
    private final ConflictDetectionResultRepository conflictDetectionResultRepository;
    private final NovelRepository novelRepository;
    private final UserRepository userRepository;

    @Transactional
    public EpisodeResponseDto createEpisode(String email, Long novelId, EpisodeCreateRequestDto dto) {
        User user = findUserByEmail(email);
        Novel novel = findNovelById(novelId);
        validateOwner(novel, user);

        if (episodeRepository.existsByNovelAndEpisodeNumber(novel, dto.getEpisodeNumber())) {
            throw new IllegalArgumentException(dto.getEpisodeNumber() + "화는 이미 존재합니다.");
        }

        Episode episode = Episode.builder()
                .novel(novel)
                .title(dto.getTitle())
                .episodeNumber(dto.getEpisodeNumber())
                .content(dto.getContent())
                .build();

        Episode saved = episodeRepository.save(episode);
        log.info("Episode created. episodeId={}, novelId={}, userId={}", saved.getId(), novelId, user.getId());
        return EpisodeResponseDto.from(saved);
    }

    @Transactional(readOnly = true)
    public List<EpisodeResponseDto> getEpisodes(String email, Long novelId) {
        User user = findUserByEmail(email);
        Novel novel = findNovelById(novelId);
        validateOwner(novel, user);

        return episodeRepository.findAllByNovelOrderByEpisodeNumberAsc(novel).stream()
                .map(EpisodeResponseDto::from)
                .toList();
    }

    // 회차 관리 목록 — 서버 사이드 페이지네이션.
    // 현재 페이지에 해당하는 회차만, 본문(content) 없이 DB에서 조회한다(LIMIT/OFFSET + COUNT 쿼리 2회).
    // 정렬은 기존 화면과 동일하게 최신 회차(회차 번호 내림차순)가 첫 페이지에 오도록 쿼리에서 처리한다.
    @Transactional(readOnly = true)
    public PageResponseDto<EpisodeListItemResponseDto> getEpisodePage(String email, Long novelId, int page, int size) {
        validatePageRequest(page, size);
        User user = findUserByEmail(email);
        Novel novel = findNovelById(novelId);
        validateOwner(novel, user);

        // 정렬은 JPQL의 order by로 고정되어 있으므로 Pageable에는 page/size만 담는다.
        return PageResponseDto.from(episodeRepository.findListItemsByNovel(novel, PageRequest.of(page, size)));
    }

    // "이전 회차" 참고 패널 전용 — 본문(content) 없이 번호+제목만 반환한다.
    // Projection 쿼리로 DB에서도 id/번호/제목 컬럼만 조회한다.
    // beforeEpisodeNumber가 있으면 그 번호보다 앞선 회차만, 없으면(회차 번호를 아직 입력하지 않은
    // 새 회차 작성 화면 등) 기존과 동일하게 전체 회차를 반환한다.
    // 선택 목록이므로 관리 목록의 페이지당 8개 제한을 적용하지 않는다 — 1화부터 직전 회차까지 모두 선택 가능해야 한다.
    @Transactional(readOnly = true)
    public List<EpisodeBriefResponseDto> getEpisodeBriefs(String email, Long novelId, Integer beforeEpisodeNumber) {
        if (beforeEpisodeNumber != null && beforeEpisodeNumber < 1) {
            throw new IllegalArgumentException("회차 번호는 1 이상이어야 합니다.");
        }
        User user = findUserByEmail(email);
        Novel novel = findNovelById(novelId);
        validateOwner(novel, user);

        return beforeEpisodeNumber == null
                ? episodeRepository.findBriefsByNovel(novel)
                : episodeRepository.findBriefsByNovelBefore(novel, beforeEpisodeNumber);
    }

    @Transactional(readOnly = true)
    public EpisodeResponseDto getEpisode(String email, Long episodeId) {
        User user = findUserByEmail(email);
        Episode episode = findEpisodeById(episodeId);
        validateOwner(episode.getNovel(), user);

        return EpisodeResponseDto.from(episode);
    }

    @Transactional
    public EpisodeResponseDto updateEpisode(String email, Long episodeId, EpisodeUpdateRequestDto dto) {
        User user = findUserByEmail(email);
        Episode episode = findEpisodeById(episodeId);
        validateOwner(episode.getNovel(), user);

        // 회차 번호가 변경되는 경우에만 중복 체크
        if (episode.getEpisodeNumber() != dto.getEpisodeNumber()
                && episodeRepository.existsByNovelAndEpisodeNumber(episode.getNovel(), dto.getEpisodeNumber())) {
            throw new IllegalArgumentException(dto.getEpisodeNumber() + "화는 이미 존재합니다.");
        }

        episode.update(dto.getTitle(), dto.getEpisodeNumber(), dto.getContent());
        log.info("Episode updated. episodeId={}, userId={}", episodeId, user.getId());
        return EpisodeResponseDto.from(episode);
    }

    @Transactional
    public void deleteEpisode(String email, Long episodeId) {
        User user = findUserByEmail(email);
        Episode episode = findEpisodeById(episodeId);
        validateOwner(episode.getNovel(), user);

        // 삭제 순서: EpisodeCharacter → EpisodeWorldSetting → EpisodeSummary → ConflictDetectionResult → Episode
        episodeCharacterRepository.deleteAllByEpisode(episode);
        episodeWorldSettingRepository.deleteAllByEpisode(episode);
        episodeSummaryRepository.findByEpisode(episode)
                .ifPresent(episodeSummaryRepository::delete);
        conflictDetectionResultRepository.findByEpisode(episode)
                .ifPresent(conflictDetectionResultRepository::delete);
        episodeRepository.delete(episode);
        log.info("Episode deleted. episodeId={}, userId={}", episodeId, user.getId());
    }

    // 잘못된 페이지 요청은 DB 조회 전에 400(IllegalArgumentException → GlobalExceptionHandler)으로 거절한다.
    private void validatePageRequest(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("페이지 번호는 0 이상이어야 합니다.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("페이지 크기는 1 이상 " + MAX_PAGE_SIZE + " 이하여야 합니다.");
        }
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmailAndDeletedAtIsNull(email)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));
    }

    private Novel findNovelById(Long novelId) {
        return novelRepository.findById(novelId)
                .orElseThrow(() -> new IllegalArgumentException("작품을 찾을 수 없습니다."));
    }

    private Episode findEpisodeById(Long episodeId) {
        return episodeRepository.findById(episodeId)
                .orElseThrow(() -> new IllegalArgumentException("회차를 찾을 수 없습니다."));
    }

    // novel.getUser()를 통해 소유자 검증 — Episode는 Novel을 통해 User에 도달
    private void validateOwner(Novel novel, User user) {
        if (!novel.getUser().getId().equals(user.getId())) {
            throw new SecurityException("해당 작품에 대한 권한이 없습니다.");
        }
    }
}
