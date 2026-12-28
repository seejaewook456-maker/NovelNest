import { useParams } from 'react-router-dom';
import LoadingSpinner from '../components/LoadingSpinner';
import AiChatPanel from '../components/AiChatPanel';
import { useNovelLayout } from '../hooks/useNovelLayout';

// 작품 홈(작품 선택 직후 화면) — 작품 소개 + 작품 정보 챗봇.
// 회차/메모/인물/세계관 관리로 가는 이동 카드는 좌측 공통 메뉴 바(NovelSidebar)가 대신하므로 제거했다.
// 작품 정보는 공통 레이아웃(NovelLayout)이 작품 ID당 한 번 조회한 값을 재사용한다(중복 조회 없음).
export default function NovelDetailPage() {
  const { novelId } = useParams<{ novelId: string }>();
  const layout = useNovelLayout();
  const novel = layout?.novel ?? null;
  const error = layout?.novelError ?? '';

  if (error) return <p className="error-message">{error}</p>;
  if (!novel) return <LoadingSpinner />;

  const id = Number(novelId);

  return (
    <div>
      {/* 작품 제목/장르/소개는 사용자가 작성한 콘텐츠이므로 세션 리플레이에서 마스킹한다 */}
      <div className="novel-info-card" data-clarity-mask="true">
        <h2>{novel.title}</h2>
        <span className="genre-badge">{novel.genre}</span>
        {novel.description && <p className="description">{novel.description}</p>}
      </div>

      <AiChatPanel novelId={id} />
    </div>
  );
}
