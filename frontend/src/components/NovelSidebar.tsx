import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';

// 작품 관리 메뉴 — 라우트 handle.novelSection 값과 같다. null이면 작품 홈(소개 + 챗봇).
export type NovelSection = 'episodes' | 'memos' | 'characters' | 'worldSettings';

// EpisodeToolRail과 같은 인라인 SVG 라인 아이콘(외부 아이콘 라이브러리 없음, currentColor 상속)
const svgProps = {
  width: 18,
  height: 18,
  viewBox: '0 0 24 24',
  fill: 'none',
  stroke: 'currentColor',
  strokeWidth: 2,
  strokeLinecap: 'round' as const,
  strokeLinejoin: 'round' as const,
  'aria-hidden': true,
};

const EpisodesIcon = () => (
  <svg {...svgProps}>
    <path d="M2 4.5A2.5 2.5 0 0 1 4.5 2H9a4 4 0 0 1 4 4v14a3 3 0 0 0-3-3H2z" />
    <path d="M22 4.5A2.5 2.5 0 0 0 19.5 2H15a4 4 0 0 0-4 4v14a3 3 0 0 1 3-3h8z" />
  </svg>
);

const MemoIcon = () => (
  <svg {...svgProps}>
    <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
    <polyline points="14 2 14 8 20 8" />
    <line x1="8" y1="13" x2="16" y2="13" />
    <line x1="8" y1="17" x2="16" y2="17" />
  </svg>
);

const CharacterIcon = () => (
  <svg {...svgProps}>
    <circle cx="12" cy="8" r="4" />
    <path d="M4 21v-1a8 8 0 0 1 16 0v1" />
  </svg>
);

const WorldviewIcon = () => (
  <svg {...svgProps}>
    <circle cx="12" cy="12" r="10" />
    <line x1="2" y1="12" x2="22" y2="12" />
    <path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z" />
  </svg>
);

interface MenuItem {
  section: NovelSection;
  label: string;
  path: (novelId: number) => string;
  icon: ReactNode;
}

// 기존 URL을 그대로 사용한다(경로 변경 없음)
const MENU_ITEMS: MenuItem[] = [
  { section: 'episodes', label: '회차 관리', path: (id) => `/novels/${id}/episodes`, icon: <EpisodesIcon /> },
  { section: 'memos', label: '메모 관리', path: (id) => `/novels/${id}/memos`, icon: <MemoIcon /> },
  { section: 'characters', label: '인물 관리', path: (id) => `/novels/${id}/characters`, icon: <CharacterIcon /> },
  { section: 'worldSettings', label: '세계관 관리', path: (id) => `/novels/${id}/world-settings`, icon: <WorldviewIcon /> },
];

interface Props {
  // 현재 작품 ID — 회차/메모 상세에 URL로 직접 들어와 아직 데이터가 로드되기 전이면 null
  novelId: number | null;
  novelTitle: string | null;
  // 현재 URL 기준 활성 메뉴(null = 작품 홈 또는 알 수 없음)
  activeSection: NovelSection | null;
  isHome: boolean;
}

// 작품 공통 레이아웃의 좌측 메뉴 바. 실제 이동은 <Link>(React Router)로 하므로 URL이 바뀌고,
// 회차 작성/수정 화면의 "저장되지 않은 변경사항" 이동 차단(useBlocker)도 그대로 동작한다.
export default function NovelSidebar({ novelId, novelTitle, activeSection, isHome }: Props) {
  return (
    <aside className="novel-sidebar" aria-label="작품 관리 메뉴">
      {novelId !== null ? (
        <Link
          to={`/novels/${novelId}`}
          className={`novel-sidebar-home${isHome ? ' active' : ''}`}
          title="작품 홈(소개 · 작품 정보 챗봇)"
          data-clarity-mask="true"
        >
          <span className="novel-sidebar-home-caption">작품 홈</span>
          <span className="novel-sidebar-title">{novelTitle ?? '작품'}</span>
        </Link>
      ) : (
        <div className="novel-sidebar-home disabled">
          <span className="novel-sidebar-home-caption">작품 홈</span>
          <span className="novel-sidebar-title">불러오는 중…</span>
        </div>
      )}

      <nav className="novel-sidebar-nav">
        {MENU_ITEMS.map((item) => {
          const active = activeSection === item.section;
          const content = (
            <>
              <span className="novel-sidebar-icon">{item.icon}</span>
              <span className="novel-sidebar-label">{item.label}</span>
            </>
          );
          return novelId !== null ? (
            <Link
              key={item.section}
              to={item.path(novelId)}
              className={`novel-sidebar-item${active ? ' active' : ''}`}
              aria-current={active ? 'page' : undefined}
            >
              {content}
            </Link>
          ) : (
            <span key={item.section} className={`novel-sidebar-item disabled${active ? ' active' : ''}`}>
              {content}
            </span>
          );
        })}
      </nav>

      <Link to="/novels" className="novel-sidebar-back">
        ← 작품 목록
      </Link>
    </aside>
  );
}
