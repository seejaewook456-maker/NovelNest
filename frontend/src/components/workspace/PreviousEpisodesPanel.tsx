import { useEffect, useState } from 'react';
import { getEpisode, getEpisodeBriefs } from '../../api/episodeApi';
import type { Episode, EpisodeBrief } from '../../types/episode';
import LoadingSpinner from '../LoadingSpinner';
import EmptyState from '../EmptyState';
import BackLink from '../BackLink';

interface PreviousEpisodesPanelProps {
  novelId: number;
  // 현재 작성/수정 중인 회차 번호 — 이 값보다 작은 회차만 "이전 회차"로 보여준다.
  // 아직 회차 번호를 입력하지 않은 새 회차 작성 화면에서는 null일 수 있으며,
  // 이 경우 무엇이 "이전"인지 알 수 없으므로 전체 회차를 보여준다.
  // 필터링은 서버(beforeEpisodeNumber)에서 하므로 현재 회차 이후의 데이터는 내려받지 않는다.
  currentEpisodeNumber: number | null;
}

// 회차 작성/수정 중 이전 회차 본문을 참고하기 위한 조회 전용(Read-only) 패널.
// 목록 → 상세 전환 구조는 MemoReferencePanel(인라인 아코디언)과 달리, 회차 본문은 길어서
// "목록 화면"과 "상세 화면"을 완전히 분리하고 상세에서는 back 링크로 목록에 돌아가는 방식을 쓴다.
//
// 조회 구조: 목록은 id/번호/제목만 담은 경량 API로 받고, 본문은 사용자가 회차를 고른 순간
// 그 회차 하나만 상세 API로 받는다(목록 단계에서 본문을 미리 받지 않음).
// 본문은 캐시하지 않고 선택할 때마다 새로 받는다 — 다른 화면에서 수정된 회차의 오래된 본문이
// 보이는 일을 막고, 이전 회차 본문이 메모리에 계속 쌓이지 않게 하기 위함이다.

// 회차 번호 입력 중(예: 1 → 12 → 120) 키 입력마다 목록을 다시 요청하지 않도록 잠시 기다린다.
const EPISODE_NUMBER_DEBOUNCE_MS = 300;
export default function PreviousEpisodesPanel({ novelId, currentEpisodeNumber }: PreviousEpisodesPanelProps) {
  // ── 목록 상태 ──
  const [beforeNumber, setBeforeNumber] = useState(currentEpisodeNumber);
  const [listReloadToken, setListReloadToken] = useState(0);
  const [list, setList] = useState<{ key: string; episodes: EpisodeBrief[] } | null>(null);
  const [listFailure, setListFailure] = useState<{ key: string; message: string } | null>(null);

  // ── 선택한 회차 본문 상태 (목록 상태와 분리) ──
  const [selectedId, setSelectedId] = useState<number | null>(null);
  // 같은 회차를 다시 골라도 최신 본문을 새로 받도록 선택할 때마다 증가시키는 번호
  const [selectSeq, setSelectSeq] = useState(0);
  const [detail, setDetail] = useState<{ key: string; episode: Episode } | null>(null);
  const [detailFailure, setDetailFailure] = useState<{ key: string; message: string } | null>(null);

  // 작품이 바뀌면 이전 작품의 선택 상태를 초기화한다(렌더링 중 상태 보정 — React 권장 방식).
  const [trackedNovelId, setTrackedNovelId] = useState(novelId);
  if (trackedNovelId !== novelId) {
    setTrackedNovelId(novelId);
    setSelectedId(null);
  }

  // 작성 중인 회차 번호 변경을 잠시 모았다가 반영(디바운스)
  useEffect(() => {
    if (currentEpisodeNumber === beforeNumber) return;
    const timer = setTimeout(() => setBeforeNumber(currentEpisodeNumber), EPISODE_NUMBER_DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [currentEpisodeNumber, beforeNumber]);

  const listKey = `${novelId}|${beforeNumber ?? ''}|${listReloadToken}`;
  const error = listFailure?.key === listKey ? listFailure.message : '';
  // 새 목록을 받기 전까지는 직전 목록을 유지하지 않고 로딩으로 표시한다(다른 기준의 목록이 섞여 보이지 않게).
  const episodes = list?.key === listKey ? list.episodes : null;
  const loading = episodes === null && !error;

  useEffect(() => {
    // 작품/기준 회차가 바뀌면 cleanup에서 cancelled=true → 늦게 도착한 이전 응답은 버린다.
    let cancelled = false;
    const key = `${novelId}|${beforeNumber ?? ''}|${listReloadToken}`;
    getEpisodeBriefs(novelId, beforeNumber)
      .then((data) => {
        if (cancelled) return;
        setList({ key, episodes: data });
        // 보고 있던 회차가 새 목록에 없으면(삭제되었거나 기준 번호가 바뀌어 더 이상 "이전 회차"가 아님) 목록으로 돌아간다
        setSelectedId((prev) => (prev !== null && !data.some((e) => e.id === prev) ? null : prev));
      })
      .catch((err) => {
        if (cancelled) return;
        setListFailure({ key, message: err instanceof Error ? err.message : '목록 조회 실패' });
      });
    return () => {
      cancelled = true;
    };
  }, [novelId, beforeNumber, listReloadToken]);

  const detailKey = `${selectedId}|${selectSeq}`;
  const detailError = detailFailure?.key === detailKey ? detailFailure.message : '';
  const detailEpisode = detail?.key === detailKey ? detail.episode : null;
  const detailLoading = selectedId !== null && detailEpisode === null && !detailError;

  useEffect(() => {
    // 회차를 고르기 전에는 본문을 요청하지 않는다
    if (selectedId === null) return;
    // 빠르게 다른 회차를 고르면 이전 요청의 응답은 버려 항상 마지막으로 고른 회차의 본문만 표시한다.
    let cancelled = false;
    const key = `${selectedId}|${selectSeq}`;
    getEpisode(selectedId)
      .then((data) => {
        if (!cancelled) setDetail({ key, episode: data });
      })
      .catch((err) => {
        if (!cancelled) setDetailFailure({ key, message: err instanceof Error ? err.message : '회차 조회 실패' });
      });
    return () => {
      cancelled = true;
    };
  }, [selectedId, selectSeq]);

  const handleSelect = (id: number) => {
    setSelectedId(id);
    setSelectSeq((n) => n + 1);
  };

  const handleBack = () => {
    // 본문 조회에 실패했다면(다른 화면에서 삭제된 경우 등) 목록을 새로 받아 사라진 회차를 정리한다
    if (detailError) setListReloadToken((t) => t + 1);
    setSelectedId(null);
  };

  if (selectedId !== null) {
    return (
      <div className="workspace-ref-panel">
        <BackLink label="← 이전 회차 목록" onClick={handleBack} />
        {detailLoading ? (
          <LoadingSpinner />
        ) : detailError ? (
          <p className="error-message">{detailError}</p>
        ) : detailEpisode ? (
          <div className="item-card workspace-ref-card" data-clarity-mask="true">
            <div className="item-card-header">
              <h3>{detailEpisode.episodeNumber}화 - {detailEpisode.title}</h3>
            </div>
            <p className="item-field workspace-ref-card-detail episode-ref-content">{detailEpisode.content}</p>
          </div>
        ) : null}
      </div>
    );
  }

  return (
    <div className="workspace-ref-panel">
      {loading ? (
        <LoadingSpinner />
      ) : error ? (
        <p className="error-message">
          {error}{' '}
          <button type="button" className="link-button" onClick={() => setListReloadToken((t) => t + 1)}>
            다시 시도
          </button>
        </p>
      ) : !episodes || episodes.length === 0 ? (
        <EmptyState message="이전 회차가 없습니다. 첫 회차에서는 이전 회차를 참고할 수 없습니다." />
      ) : (
        episodes.map((ep) => (
          <div key={ep.id} className="item-card workspace-ref-card" data-clarity-mask="true">
            <div
              className="item-card-header workspace-ref-card-header"
              role="button"
              tabIndex={0}
              onClick={() => handleSelect(ep.id)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') handleSelect(ep.id);
              }}
            >
              <h3>{ep.episodeNumber}화 - {ep.title}</h3>
            </div>
          </div>
        ))
      )}
    </div>
  );
}
