package org.example.domain.episode.repository;

import org.example.domain.episode.dto.EpisodeBriefResponseDto;
import org.example.domain.episode.dto.EpisodeListItemResponseDto;
import org.example.domain.episode.entity.Episode;
import org.example.domain.novel.entity.Novel;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface EpisodeRepository extends JpaRepository<Episode, Long> {

    List<Episode> findAllByNovelOrderByEpisodeNumberAsc(Novel novel);

    boolean existsByNovelAndEpisodeNumber(Novel novel, int episodeNumber);

    // 챗봇 통계 전용 — 전체 로드 없이 카운트만 조회
    long countByNovel(Novel novel);

    void deleteAllByNovel(Novel novel);

    // ── 회차 관리 목록(서버 사이드 페이지네이션) ──────────────────────────────
    // - 생성자 표현식으로 본문(content)을 제외한 컬럼만 SELECT한다.
    // - e.novel = :novel 은 episodes.novel_id 컬럼 비교로 번역되어 novels 테이블 JOIN이 발생하지 않는다.
    // - Pageable의 page/size가 LIMIT/OFFSET으로 DB에 그대로 적용된다(Java에서 자르지 않음).
    // - (novel_id, episode_number)가 유니크이므로 episode_number만으로 정렬 순서가 항상 결정적이다
    //   → 페이지 사이 중복/누락이 없고, 유니크 인덱스를 역순으로 읽어 별도 정렬(filesort) 없이 처리된다.
    // - countQuery를 명시해 COUNT 쿼리에도 불필요한 ORDER BY/JOIN이 붙지 않게 한다.
    @Query(value = "select new org.example.domain.episode.dto.EpisodeListItemResponseDto("
            + "e.id, e.episodeNumber, e.title, e.createdAt, e.updatedAt) "
            + "from Episode e where e.novel = :novel order by e.episodeNumber desc",
            countQuery = "select count(e) from Episode e where e.novel = :novel")
    Page<EpisodeListItemResponseDto> findListItemsByNovel(@Param("novel") Novel novel, Pageable pageable);

    // ── '이전 회차' 참고 패널 ─────────────────────────────────────────────
    // 번호+제목 선택 목록이므로 페이지 제한 없이 전체를 반환하되, id/번호/제목 3개 컬럼만 SELECT한다.
    @Query("select new org.example.domain.episode.dto.EpisodeBriefResponseDto(e.id, e.episodeNumber, e.title) "
            + "from Episode e where e.novel = :novel order by e.episodeNumber asc")
    List<EpisodeBriefResponseDto> findBriefsByNovel(@Param("novel") Novel novel);

    // 현재 작성/수정 중인 회차보다 앞선 회차만 조회 — 번호 비교(<)이므로 번호가 비연속이거나
    // 중간 회차가 삭제된 경우에도 그대로 동작한다. (novel_id, episode_number) 인덱스 범위 스캔으로 처리된다.
    @Query("select new org.example.domain.episode.dto.EpisodeBriefResponseDto(e.id, e.episodeNumber, e.title) "
            + "from Episode e where e.novel = :novel and e.episodeNumber < :beforeEpisodeNumber "
            + "order by e.episodeNumber asc")
    List<EpisodeBriefResponseDto> findBriefsByNovelBefore(@Param("novel") Novel novel,
                                                         @Param("beforeEpisodeNumber") int beforeEpisodeNumber);
}
