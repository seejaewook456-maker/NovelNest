// GET /api/ai/usage/daily 응답 — 백엔드 AiDailyUsageResponseDto와 1:1 대응.
// 프론트에서 제한·혜택 기간 계산을 다시 하지 않고, 이 값을 그대로 표시에 사용한다.
export interface AiUsageDetail {
  used: number;
  remaining: number;
  limit: number;
  // 혜택이 끝난 뒤 적용되는 기본 이용권 개수
  basicLimit?: number;
}

export type AiUsagePolicy = 'BASIC' | 'WELCOME';

// 신규 가입자 혜택 상태 — 종료 후에도 과거 기간은 내려오므로 표시 여부는 반드시 active로 판단한다.
export interface WelcomeBenefit {
  active: boolean;
  startedAt: string | null;
  expiresAt: string | null;
  remainingDays: number;
}

export type AiUsageFeature = 'summary' | 'conflict' | 'character' | 'worldview' | 'chat';

// policy / welcomeBenefit / basicLimit은 나중에 추가된 필드라, 프론트가 백엔드보다 먼저 배포된 순간에도
// 화면이 깨지지 않도록 선택 값으로 둔다(없으면 혜택 안내문을 표시하지 않는다).
export interface AiDailyUsage extends Record<AiUsageFeature, AiUsageDetail> {
  usageDate: string;
  timezone: string;
  nextResetAt: string;
  policy?: AiUsagePolicy;
  welcomeBenefit?: WelcomeBenefit;
}
