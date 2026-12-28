import type { AiUsageFeature } from '../types/aiUsage';

// AI 기능 표시 이름 — 백엔드 AiFeatureType의 라벨과 같은 문구를 사용한다. 배열 순서가 화면 표시 순서다.
export const AI_FEATURES: { key: AiUsageFeature; label: string }[] = [
  { key: 'summary', label: '회차 요약' },
  { key: 'conflict', label: '설정 충돌 감지' },
  { key: 'character', label: '등장인물 추출' },
  { key: 'worldview', label: '세계관 설정 추출' },
  { key: 'chat', label: '작품 정보 챗봇' },
];

// 이용권 소진 안내 — 백엔드의 소진 오류 메시지와 같은 문구
export const depletedMessage = (feature: AiUsageFeature): string => {
  const label = AI_FEATURES.find(({ key }) => key === feature)?.label;
  return `오늘의 ${label} 이용권을 모두 사용했습니다. AI 도구 이용권은 매일 00:00에 충전됩니다.`;
};
