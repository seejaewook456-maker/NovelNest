export interface Episode {
  id: number;
  novelId: number;
  title: string;
  episodeNumber: number;
  content: string;
  createdAt: string;
  updatedAt: string;
}

// "이전 회차" 참고 패널의 목록 조회용 경량 타입 — 본문(content) 없이 번호+제목만 가진다.
// 회차가 많은 작품에서도 목록 응답을 가볍게 유지하기 위해 Episode와 별도로 둔다.
export interface EpisodeBrief {
  id: number;
  episodeNumber: number;
  title: string;
}

// 회차 관리 목록(서버 사이드 페이지네이션)의 항목 타입 — 본문(content) 없이 목록 표시에 필요한 정보만 가진다.
export interface EpisodeListItem {
  id: number;
  episodeNumber: number;
  title: string;
  createdAt: string;
  updatedAt: string;
}

// 백엔드 공통 페이지 응답(PageResponseDto). page는 0부터 시작한다(화면에는 +1 해서 표시).
export interface PageResponse<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  first: boolean;
  last: boolean;
}

export interface EpisodeCreateRequest {
  title: string;
  episodeNumber: number;
  content: string;
}

// PATCH도 전체 교체 — 세 필드 모두 필수
export interface EpisodeUpdateRequest {
  title: string;
  episodeNumber: number;
  content: string;
}
