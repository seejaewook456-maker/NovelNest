import { useState, useEffect, useRef } from 'react';
import { useParams, useNavigate } from 'react-router-dom';
import { getEpisodePage } from '../api/episodeApi';
import type { EpisodeListItem, PageResponse } from '../types/episode';
import Button from '../components/Button';
import BackLink from '../components/BackLink';
import PageHeader from '../components/PageHeader';
import EmptyState from '../components/EmptyState';
import LoadingSpinner from '../components/LoadingSpinner';
import Pagination from '../components/Pagination';
import { clampPage } from '../lib/pagination';

// 한 페이지에 표시할 회차 수 — 서버에 그대로 size로 전달한다(서버가 DB에서 이 개수만 조회).
const EPISODES_PER_PAGE = 8;

// 회차 상세/작성/삭제 후 목록으로 돌아와도 보던 페이지가 유지되도록 작품별로 현재 페이지를 기억한다.
// (URL은 바꾸지 않음 — 저장소를 쓸 수 없는 환경이면 1페이지로 시작)
const pageStorageKey = (novelId: string | undefined) => `episodeListPage:${novelId ?? ''}`;

function loadSavedPage(novelId: string | undefined): number {
  try {
    const saved = Number(sessionStorage.getItem(pageStorageKey(novelId)));
    // 서버에 정수 page로 보내야 하므로 소수 등 비정상 값은 정수로 보정한다
    return saved >= 1 ? Math.floor(saved) : 1;
  } catch {
    return 1;
  }
}

function savePage(novelId: string | undefined, page: number) {
  try {
    sessionStorage.setItem(pageStorageKey(novelId), String(page));
  } catch {
    // 저장 실패는 무시 — 페이지 이동 자체에는 영향 없음
  }
}

export default function EpisodeListPage() {
  const { novelId } = useParams<{ novelId: string }>();
  const navigate = useNavigate();
  // 화면 기준 페이지 번호(1부터). 서버에는 currentPage - 1 로 요청한다.
  const [currentPage, setCurrentPage] = useState(() => loadSavedPage(novelId));
  // 마지막으로 성공한 응답 — 다음 페이지를 불러오는 동안에도 기존 목록을 그대로 보여주기 위해 유지한다.
  // novelId를 함께 저장해, 다른 작품으로 바뀌었을 때 이전 작품의 목록이 섞여 보이지 않게 한다.
  const [data, setData] = useState<{ novelId: string; page: PageResponse<EpisodeListItem> } | null>(null);
  // 어떤 요청(key)이 성공/실패했는지 기록해 "현재 요청"의 로딩/오류 상태를 계산한다.
  const [loadedKey, setLoadedKey] = useState('');
  const [failure, setFailure] = useState<{ key: string; message: string } | null>(null);
  // 재시도 버튼을 누를 때마다 증가 — 같은 페이지라도 다시 요청하게 만든다.
  const [reloadToken, setReloadToken] = useState(0);
  const listRef = useRef<HTMLDivElement>(null);

  // 같은 화면에서 작품만 바뀌는 경우(라우트 파라미터 변경) 해당 작품의 저장된 페이지로 초기화한다.
  // (effect가 아니라 렌더링 중 상태 보정 — React 권장 방식으로, 이전 작품 기준 요청이 나가지 않는다)
  const [trackedNovelId, setTrackedNovelId] = useState(novelId);
  if (trackedNovelId !== novelId) {
    setTrackedNovelId(novelId);
    setCurrentPage(loadSavedPage(novelId));
  }

  const requestKey = `${novelId}|${currentPage}|${reloadToken}`;
  const error = failure?.key === requestKey ? failure.message : '';
  const loading = loadedKey !== requestKey && !error;
  const pageData = data && data.novelId === novelId ? data.page : null;

  useEffect(() => {
    if (!novelId) return;
    // 페이지를 빠르게 연달아 바꾸면 이전 요청의 응답이 늦게 도착할 수 있다.
    // 페이지/작품이 바뀌면 cleanup에서 cancelled=true가 되어 그 응답은 버려진다 → 항상 마지막 요청의 결과만 표시.
    let cancelled = false;
    const key = `${novelId}|${currentPage}|${reloadToken}`;
    getEpisodePage(Number(novelId), currentPage - 1, EPISODES_PER_PAGE)
      .then((res) => {
        if (cancelled) return;
        // 저장된 페이지가 더 이상 없거나(마지막 페이지의 마지막 회차 삭제 등) 범위를 벗어나면
        // 서버가 알려준 마지막 유효 페이지로 이동해 다시 요청한다.
        const lastPage = Math.max(1, res.totalPages);
        if (currentPage > lastPage) {
          setCurrentPage(lastPage);
          savePage(novelId, lastPage);
          return;
        }
        setData({ novelId, page: res });
        setLoadedKey(key);
      })
      .catch((err) => {
        if (cancelled) return;
        setFailure({ key, message: err instanceof Error ? err.message : '목록 조회 실패' });
      });
    return () => {
      cancelled = true;
    };
  }, [novelId, currentPage, reloadToken]);

  const handleRetry = () => setReloadToken((t) => t + 1);

  // 첫 진입(아직 받은 데이터 없음): 기존과 동일하게 스피너 / 오류 메시지
  if (!pageData) {
    if (error) {
      return (
        <p className="error-message">
          {error}{' '}
          <button type="button" className="link-button" onClick={handleRetry}>
            다시 시도
          </button>
        </p>
      );
    }
    return <LoadingSpinner />;
  }

  const episodes = pageData.content;
  const hasEpisodes = pageData.totalElements > 0;
  const totalPages = Math.max(1, pageData.totalPages);

  const handlePageChange = (next: number) => {
    const target = clampPage(next, totalPages);
    // 같은 페이지를 다시 누른 경우 불필요한 요청을 보내지 않는다
    if (target === currentPage) return;
    setCurrentPage(target);
    savePage(novelId, target);
    // 목록 윗부분이 화면 위로 스크롤돼 있으면 새 페이지의 첫 회차가 보이도록 목록 시작점으로 올린다
    const listTop = listRef.current?.getBoundingClientRect().top;
    if (listTop !== undefined && listTop < 0) {
      listRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  };

  return (
    <div>
      <BackLink label="← 작품으로" onClick={() => navigate(`/novels/${novelId}`)} />

      <PageHeader
        title="회차 목록"
        action={
          hasEpisodes ? (
            <Button variant="primary" onClick={() => navigate(`/novels/${novelId}/episodes/new`)}>
              + 새 회차
            </Button>
          ) : undefined
        }
      />

      {/* 페이지 이동 중 요청이 실패한 경우 — 보던 목록은 유지하고 재시도할 수 있게 한다 */}
      {error && (
        <p className="error-message">
          {error}{' '}
          <button type="button" className="link-button" onClick={handleRetry}>
            다시 시도
          </button>
        </p>
      )}

      {!hasEpisodes ? (
        <EmptyState
          message="아직 작성된 회차가 없습니다."
          action={
            <Button variant="primary" onClick={() => navigate(`/novels/${novelId}/episodes/new`)}>
              첫 번째 회차 작성하기
            </Button>
          }
        />
      ) : (
        <>
          {/* 다음 페이지를 불러오는 동안에는 기존 목록을 흐리게 유지해 화면이 깜빡이거나 높이가 튀지 않게 한다 */}
          <div
            className="episode-list"
            ref={listRef}
            aria-busy={loading}
            style={loading ? { opacity: 0.6, transition: 'opacity 0.15s' } : undefined}
          >
            {episodes.map((ep) => (
              <div key={ep.id} className="episode-item" onClick={() => navigate(`/episodes/${ep.id}`)}>
                <div className="ep-info">
                  <span className="ep-num">{ep.episodeNumber}화</span>
                  <span className="ep-title">{ep.title}</span>
                </div>
                <span className="ep-arrow">→</span>
              </div>
            ))}
          </div>
          <Pagination currentPage={currentPage} totalPages={totalPages} onPageChange={handlePageChange} />
        </>
      )}
    </div>
  );
}
