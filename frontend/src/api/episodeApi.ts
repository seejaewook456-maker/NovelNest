import type {
  Episode,
  EpisodeBrief,
  EpisodeCreateRequest,
  EpisodeListItem,
  EpisodeUpdateRequest,
  PageResponse,
} from '../types/episode';
import { fetchWithAuth } from './fetchWithAuth';

// 회차 관리 목록 — 요청한 페이지의 회차만 본문 없이 가져온다(서버 사이드 페이지네이션).
// page는 0부터 시작하는 서버 기준 번호다(화면의 1페이지 = page 0).
export const getEpisodePage = async (
  novelId: number,
  page: number,
  size: number,
): Promise<PageResponse<EpisodeListItem>> => {
  const params = new URLSearchParams({ page: String(page), size: String(size) });
  const json = await fetchWithAuth<PageResponse<EpisodeListItem>>(`/novels/${novelId}/episodes/paged?${params}`);
  return json.data!;
};

// "이전 회차" 참고 패널 전용 — 본문 없이 번호+제목만 가져온다.
// beforeEpisodeNumber를 주면 서버가 그 번호보다 앞선 회차만 돌려준다(없으면 전체).
export const getEpisodeBriefs = async (
  novelId: number,
  beforeEpisodeNumber?: number | null,
): Promise<EpisodeBrief[]> => {
  const query = beforeEpisodeNumber != null ? `?beforeEpisodeNumber=${beforeEpisodeNumber}` : '';
  const json = await fetchWithAuth<EpisodeBrief[]>(`/novels/${novelId}/episodes/brief${query}`);
  return json.data!;
};

export const createEpisode = async (novelId: number, body: EpisodeCreateRequest): Promise<Episode> => {
  const json = await fetchWithAuth<Episode>(`/novels/${novelId}/episodes`, {
    method: 'POST',
    body: JSON.stringify(body),
  });
  return json.data!;
};

export const getEpisode = async (episodeId: number): Promise<Episode> => {
  const json = await fetchWithAuth<Episode>(`/episodes/${episodeId}`);
  return json.data!;
};

export const updateEpisode = async (episodeId: number, body: EpisodeUpdateRequest): Promise<Episode> => {
  const json = await fetchWithAuth<Episode>(`/episodes/${episodeId}`, {
    method: 'PATCH',
    body: JSON.stringify(body),
  });
  return json.data!;
};

export const deleteEpisode = async (episodeId: number): Promise<void> => {
  await fetchWithAuth(`/episodes/${episodeId}`, { method: 'DELETE' });
};
