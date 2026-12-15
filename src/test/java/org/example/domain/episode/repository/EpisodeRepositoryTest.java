package org.example.domain.episode.repository;

import jakarta.persistence.EntityManager;
import org.example.domain.episode.dto.EpisodeBriefResponseDto;
import org.example.domain.episode.dto.EpisodeListItemResponseDto;
import org.example.domain.episode.entity.Episode;
import org.example.domain.novel.entity.Novel;
import org.example.domain.user.entity.Provider;
import org.example.domain.user.entity.User;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

// 실제 DB(H2)에 쿼리를 실행해 회차 목록 조회의 SQL 구조를 검증한다.
// Hibernate StatementInspector로 실제 실행되는 SQL 문자열만 가로채 검사한다 —
// 바인딩 값(사용자 원고 본문 등)은 SQL 문자열에 포함되지 않으므로 민감한 데이터가 로그에 남지 않는다.
@DataJpaTest(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "org.example.domain.episode.repository.EpisodeRepositoryTest$SqlCapture")
class EpisodeRepositoryTest {

    // 테스트 전용 SQL 캡처기 — Hibernate가 SQL을 실행하기 직전에 호출한다.
    public static class SqlCapture implements StatementInspector {
        static final List<String> SQLS = Collections.synchronizedList(new ArrayList<>());

        @Override
        public String inspect(String sql) {
            SQLS.add(sql.toLowerCase(Locale.ROOT));
            return sql;
        }
    }

    @Autowired
    private EpisodeRepository episodeRepository;
    @Autowired
    private EntityManager em;

    private Novel novel;
    private Novel otherNovel;

    @BeforeEach
    void setUp() {
        User user = User.builder().email("writer@example.com").password("pw").nickname("작가").provider(Provider.LOCAL).build();
        em.persist(user);
        novel = Novel.builder().user(user).title("작품").genre("판타지").description("설명").build();
        otherNovel = Novel.builder().user(user).title("다른 작품").genre("로맨스").description("설명").build();
        em.persist(novel);
        em.persist(otherNovel);
    }

    private void saveEpisodes(Novel target, int... numbers) {
        for (int n : numbers) {
            em.persist(Episode.builder().novel(target).title(n + "화 제목").episodeNumber(n).content("본문 " + n).build());
        }
        // 영속성 컨텍스트를 비워, 이후 조회가 1차 캐시가 아닌 실제 SQL로 수행되게 한다
        em.flush();
        em.clear();
        SqlCapture.SQLS.clear();
    }

    private int[] range(int from, int to) {
        return java.util.stream.IntStream.rangeClosed(from, to).toArray();
    }

    // ── 서버 사이드 페이지네이션 ──────────────────────────────────────

    @ParameterizedTest(name = "회차 {0}개 → 총 {1}페이지")
    @CsvSource({"0,0", "1,1", "8,1", "9,2", "16,2", "17,3", "120,15"})
    void 회차_수에_따라_전체_페이지_수가_계산된다(int count, int expectedPages) {
        if (count > 0) saveEpisodes(novel, range(1, count));

        Page<EpisodeListItemResponseDto> page = episodeRepository.findListItemsByNovel(novel, PageRequest.of(0, 8));

        assertThat(page.getTotalElements()).isEqualTo(count);
        assertThat(page.getTotalPages()).isEqualTo(expectedPages);
        assertThat(page.getContent()).hasSize(Math.min(count, 8));
    }

    @Test
    void 최신_회차부터_내림차순으로_페이지가_나뉜다() {
        saveEpisodes(novel, range(1, 17));

        List<Integer> first = numbers(episodeRepository.findListItemsByNovel(novel, PageRequest.of(0, 8)));
        List<Integer> second = numbers(episodeRepository.findListItemsByNovel(novel, PageRequest.of(1, 8)));
        Page<EpisodeListItemResponseDto> lastPage = episodeRepository.findListItemsByNovel(novel, PageRequest.of(2, 8));

        assertThat(first).containsExactly(17, 16, 15, 14, 13, 12, 11, 10);
        assertThat(second).containsExactly(9, 8, 7, 6, 5, 4, 3, 2);
        // 마지막 페이지의 남은 회차
        assertThat(numbers(lastPage)).containsExactly(1);
        assertThat(lastPage.isLast()).isTrue();
    }

    @Test
    void 범위를_벗어난_페이지는_빈_목록과_전체_개수를_반환한다() {
        saveEpisodes(novel, range(1, 9));

        Page<EpisodeListItemResponseDto> page = episodeRepository.findListItemsByNovel(novel, PageRequest.of(5, 8));

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isEqualTo(9);
        assertThat(page.getTotalPages()).isEqualTo(2);
    }

    @Test
    void 다른_작품의_회차는_섞이지_않는다() {
        saveEpisodes(otherNovel, range(1, 5));
        saveEpisodes(novel, 1, 2);

        Page<EpisodeListItemResponseDto> page = episodeRepository.findListItemsByNovel(novel, PageRequest.of(0, 8));

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(numbers(page)).containsExactly(2, 1);
    }

    @Test
    void 목록_페이지_조회_SQL은_본문을_제외하고_LIMIT을_적용하며_JOIN이_없다() {
        saveEpisodes(novel, range(1, 20));

        episodeRepository.findListItemsByNovel(novel, PageRequest.of(1, 8));

        List<String> sqls = List.copyOf(SqlCapture.SQLS);
        // 본문 조회 1회 + COUNT 1회 — N+1 없음
        assertThat(sqls).hasSize(2);
        String select = sqls.stream().filter(s -> !s.contains("count(")).findFirst().orElseThrow();
        String count = sqls.stream().filter(s -> s.contains("count(")).findFirst().orElseThrow();

        assertThat(select).doesNotContain("content");
        assertThat(select).contains("order by").contains("desc");
        // H2 방언은 offset ... fetch first ... / MySQL 방언은 limit ?,? 로 번역된다
        assertThat(select).containsAnyOf("limit", "fetch first", "offset");
        assertThat(select).doesNotContain("join");
        assertThat(count).doesNotContain("join").doesNotContain("content").doesNotContain("order by");
    }

    @Test
    void 첫_페이지에_전체가_들어오면_COUNT_쿼리를_생략한다() {
        saveEpisodes(novel, range(1, 3));

        Page<EpisodeListItemResponseDto> page = episodeRepository.findListItemsByNovel(novel, PageRequest.of(0, 8));

        // Spring Data는 첫 페이지 결과가 size보다 적으면 그 개수를 그대로 전체 개수로 쓴다
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(SqlCapture.SQLS).hasSize(1);
    }

    // ── 이전 회차 목록 ──────────────────────────────────────────────

    @Test
    void 이전_회차는_기준_번호보다_앞선_회차만_오름차순으로_반환한다() {
        // 번호가 비연속(4화 없음)인 경우도 포함
        saveEpisodes(novel, 1, 2, 3, 5, 6);

        List<EpisodeBriefResponseDto> result = episodeRepository.findBriefsByNovelBefore(novel, 6);

        assertThat(result).extracting(EpisodeBriefResponseDto::getEpisodeNumber).containsExactly(1, 2, 3, 5);
    }

    @Test
    void 첫_회차_기준이면_이전_회차가_없다() {
        saveEpisodes(novel, 1, 2);

        assertThat(episodeRepository.findBriefsByNovelBefore(novel, 1)).isEmpty();
    }

    @Test
    void 이전_회차_목록에는_페이지_제한이_없다() {
        saveEpisodes(novel, range(1, 100));

        List<EpisodeBriefResponseDto> result = episodeRepository.findBriefsByNovelBefore(novel, 100);

        assertThat(result).hasSize(99);
        assertThat(result.get(0).getEpisodeNumber()).isEqualTo(1);
        assertThat(result.get(98).getEpisodeNumber()).isEqualTo(99);
    }

    @Test
    void 기준_번호가_없으면_전체_회차를_반환한다() {
        saveEpisodes(otherNovel, 1);
        saveEpisodes(novel, 2, 1, 3);

        assertThat(episodeRepository.findBriefsByNovel(novel))
                .extracting(EpisodeBriefResponseDto::getEpisodeNumber).containsExactly(1, 2, 3);
    }

    @Test
    void 이전_회차_목록_SQL은_본문_컬럼과_JOIN_없이_한_번만_실행된다() {
        saveEpisodes(novel, range(1, 30));

        episodeRepository.findBriefsByNovelBefore(novel, 30);
        episodeRepository.findBriefsByNovel(novel);

        assertThat(SqlCapture.SQLS).hasSize(2);
        assertThat(SqlCapture.SQLS).allSatisfy(sql -> {
            assertThat(sql).doesNotContain("content");
            assertThat(sql).doesNotContain("join");
            assertThat(sql).doesNotContain("created_at");
        });
    }

    @Test
    void 회차_상세_조회는_해당_회차_한_건의_본문만_읽는다() {
        saveEpisodes(novel, range(1, 10));
        Long targetId = episodeRepository.findBriefsByNovel(novel).get(4).getId();
        SqlCapture.SQLS.clear();

        Episode episode = episodeRepository.findById(targetId).orElseThrow();

        assertThat(episode.getContent()).isEqualTo("본문 5");
        assertThat(SqlCapture.SQLS).hasSize(1);
        assertThat(SqlCapture.SQLS.get(0)).contains("content").contains("where");
    }

    private List<Integer> numbers(Page<EpisodeListItemResponseDto> page) {
        return page.getContent().stream().map(EpisodeListItemResponseDto::getEpisodeNumber).toList();
    }
}
