import { useEffect, useLayoutEffect } from 'react';
import { useLocation, useOutletContext } from 'react-router-dom';
import type { Novel } from '../types/novel';

// 작품 공통 레이아웃(NovelLayout)이 하위 페이지에 내려주는 값 — docs/NOVEL_LAYOUT.md
export interface NovelLayoutContext {
  // 현재 작품 정보(사이드바와 공유). 레이아웃이 작품 ID당 한 번만 조회한다. 조회 전/실패 시 null.
  novel: Novel | null;
  novelError: string;
  // URL에 작품 ID가 없는 페이지(/episodes/:id, /memos/:id)가 불러온 데이터의 작품 ID를 레이아웃에 알려준다.
  // pathname은 알려주는 페이지 자신의 경로 — 다른 경로로 이동한 뒤에는 이 값이 쓰이지 않는다.
  reportNovelId: (pathname: string, novelId: number) => void;
  // 좌측 공통 메뉴 바를 숨긴다(집필 전용 화면). 반환된 함수를 호출하면 숨김이 해제된다.
  hideSidebar: () => () => void;
}

// 레이아웃 밖에서 렌더링되는 경우(예: 테스트, 향후 다른 레이아웃 재사용)에도 깨지지 않도록 undefined를 허용한다.
export function useNovelLayout(): NovelLayoutContext | undefined {
  return useOutletContext<NovelLayoutContext | undefined>();
}

// 회차/메모 상세처럼 URL에 작품 ID가 없는 페이지에서 호출한다 — 데이터가 로드되어 작품 ID를 알게 되면
// 사이드바가 해당 작품 기준으로 표시된다. 값이 바뀔 때만 알리므로 추가 API 호출은 없다.
export function useReportNovelId(novelId: number | null | undefined): void {
  const reportNovelId = useNovelLayout()?.reportNovelId;
  const { pathname } = useLocation();
  useEffect(() => {
    if (reportNovelId && novelId) reportNovelId(pathname, novelId);
  }, [reportNovelId, pathname, novelId]);
}

// 회차 작성/수정 화면(EpisodeWorkspace)에서 호출 — 마운트되어 있는 동안 좌측 공통 메뉴 바를 렌더링하지 않아
// 집필 공간을 사이드바 도입 이전과 같은 폭으로 되돌린다. 회차 수정은 별도 URL 없이 /episodes/:id 안의 편집
// 상태라 라우트만으로는 구분할 수 없어 이 방식을 쓴다. 화면이 그려지기 전에 적용되도록 useLayoutEffect를
// 사용한다(사이드바가 잠깐 보였다 사라지는 깜빡임 방지). 언마운트(수정 완료/취소/페이지 이동) 시 자동 복원.
export function useHideNovelSidebar(): void {
  const hideSidebar = useNovelLayout()?.hideSidebar;
  useLayoutEffect(() => {
    if (!hideSidebar) return;
    return hideSidebar();
  }, [hideSidebar]);
}
