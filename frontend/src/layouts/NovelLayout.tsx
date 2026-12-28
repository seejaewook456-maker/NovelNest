import { useCallback, useEffect, useMemo, useState } from 'react';
import { Outlet, useLocation, useMatches, useParams } from 'react-router-dom';
import { getNovel } from '../api/novelApi';
import type { Novel } from '../types/novel';
import NovelSidebar from '../components/NovelSidebar';
import type { NovelSection } from '../components/NovelSidebar';
import type { NovelLayoutContext } from '../hooks/useNovelLayout';

interface RouteHandle {
  novelSection?: NovelSection;
  // 회차 작성, 추출 결과 검토처럼 URL만으로 집중 화면임을 알 수 있는 라우트 — 좌측 메뉴 바를 처음부터 숨긴다
  hideNovelSidebar?: boolean;
}

interface NovelData {
  novelId: number;
  novel: Novel | null;
  error: string;
}

// 작품 선택 이후의 공통 레이아웃 — 좌측 작품 관리 메뉴 바 + 우측 콘텐츠(<Outlet />).
// 하위 라우트가 바뀌어도 이 컴포넌트(사이드바·작품 정보 상태)는 그대로 유지되고 우측 페이지만 바뀐다.
// docs/NOVEL_LAYOUT.md 참고.
export default function NovelLayout() {
  const params = useParams<{ novelId?: string }>();
  const location = useLocation();
  const matches = useMatches();

  // ── 현재 작품 ID 결정 (URL 기준) ──
  // 1) /novels/:novelId/... 경로의 novelId
  // 2) 인물/세계관 추출 검토 화면처럼 history state로 novelId를 넘겨받는 경로
  // 3) /episodes/:id, /memos/:id — 페이지가 데이터를 불러온 뒤 reportNovelId로 알려준 값(같은 경로일 때만 유효)
  const [reported, setReported] = useState<{ pathname: string; novelId: number } | null>(null);

  const urlNovelId = Number(params.novelId) > 0 ? Number(params.novelId) : null;
  const stateNovelId = (location.state as { novelId?: unknown } | null)?.novelId;
  const resolvedNovelId =
    urlNovelId ??
    (typeof stateNovelId === 'number' && stateNovelId > 0 ? stateNovelId : null) ??
    (reported && reported.pathname === location.pathname ? reported.novelId : null);

  // 회차 목록 → 회차 상세처럼 같은 작품 안에서 이동할 때, 상세 데이터가 로드되기 전 잠깐 동안
  // 사이드바가 비지 않도록 마지막으로 확인된 작품 ID를 유지한다(렌더 중 상태 조정 패턴).
  const [novelId, setNovelId] = useState<number | null>(resolvedNovelId);
  if (resolvedNovelId !== null && resolvedNovelId !== novelId) {
    setNovelId(resolvedNovelId);
  }

  const reportNovelId = useCallback((pathname: string, id: number) => {
    setReported((prev) => (prev && prev.novelId === id && prev.pathname === pathname ? prev : { pathname, novelId: id }));
  }, []);

  // ── 작품 정보: 작품 ID당 한 번만 조회 (메뉴 이동 시 재조회하지 않음) ──
  const [novelData, setNovelData] = useState<NovelData | null>(null);
  useEffect(() => {
    if (novelId === null) return;
    let cancelled = false;
    getNovel(novelId)
      .then((novel) => {
        if (!cancelled) setNovelData({ novelId, novel, error: '' });
      })
      .catch((err) => {
        if (!cancelled) {
          setNovelData({ novelId, novel: null, error: err instanceof Error ? err.message : '조회 실패' });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [novelId]);

  // 다른 작품으로 이동했다면 이전 작품 정보는 쓰지 않는다
  const current = novelData && novelData.novelId === novelId ? novelData : null;

  // ── 활성 메뉴: 현재 매칭된 라우트의 handle로 판단 (새로고침/뒤로 가기/직접 접근에도 동일) ──
  const leafHandle = matches[matches.length - 1]?.handle as RouteHandle | undefined;
  const activeSection = leafHandle?.novelSection ?? null;
  const isHome = urlNovelId !== null && activeSection === null;

  // ── 좌측 메뉴 바 숨김(회차 작성/수정, 추출 결과 검토 화면) ──
  // 회차 작성·추출 결과 검토: 라우트 handle로 판단. 회차 수정: URL이 없는 편집 상태라 EpisodeWorkspace가 마운트되어 있는 동안 요청한다.
  const [hideRequests, setHideRequests] = useState(0);
  const hideSidebar = useCallback(() => {
    setHideRequests((n) => n + 1);
    let released = false;
    return () => {
      if (released) return;
      released = true;
      setHideRequests((n) => n - 1);
    };
  }, []);
  const sidebarHidden = leafHandle?.hideNovelSidebar === true || hideRequests > 0;

  const context = useMemo<NovelLayoutContext>(
    () => ({ novel: current?.novel ?? null, novelError: current?.error ?? '', reportNovelId, hideSidebar }),
    [current, reportNovelId, hideSidebar],
  );

  // 숨길 때는 사이드바를 아예 렌더링하지 않는다(폭이 빈 공간으로 남지 않음).
  // {조건 && <NovelSidebar/>} 형태라 숨김 여부와 관계없이 콘텐츠 영역은 항상 같은 자리(두 번째 자식)에 있어,
  // 숨김/표시 전환 시 페이지(작성 중인 본문 입력)가 다시 생성되지 않는다.
  return (
    <div className={`novel-layout${sidebarHidden ? ' sidebar-hidden' : ''}`}>
      {!sidebarHidden && (
        <NovelSidebar
          novelId={novelId}
          novelTitle={current?.novel?.title ?? null}
          activeSection={activeSection}
          isHome={isHome}
        />
      )}
      <div className="novel-layout-content">
        <main className="main-content">
          <Outlet context={context} />
        </main>
      </div>
    </div>
  );
}
