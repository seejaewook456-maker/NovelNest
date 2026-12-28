import { ApiError } from '../api/fetchWithAuth';
import { ANALYTICS_EVENTS, type AnalyticsEventName } from '../constants/analyticsEvents';
import { fetchAiUsage, getAiUsageState } from '../state/aiUsageStore';
import type { AiUsageFeature } from '../types/aiUsage';
import { trackEvent } from './analytics';

// AI 실행이 끝났을 때 공통으로 하는 일(분석 이벤트 전송 + 이용권 재조회)을 모은 곳.
// 이벤트에는 기능 종류·이용권 정책·오류 코드만 담는다. 본문/질문/답변/이메일 등은 절대 담지 않는다.

const params = (feature: AiUsageFeature, extra: Record<string, string> = {}): Record<string, string> => {
  const policy = getAiUsageState().usage?.policy;
  return { ai_feature: feature, ...(policy ? { usage_policy: policy } : {}), ...extra };
};

export function reportAiSuccess(eventName: AnalyticsEventName, feature: AiUsageFeature): void {
  trackEvent(eventName, params(feature));
  void fetchAiUsage().then(() => {
    // 방금 성공한 실행으로 마지막 이용권을 쓴 경우에만 소진 이벤트를 보낸다(이후에는 버튼이 잠겨 중복되지 않음)
    if (getAiUsageState().usage?.[feature].remaining === 0) {
      trackEvent(ANALYTICS_EVENTS.AI_USAGE_DEPLETED, params(feature));
    }
  });
}

export function reportAiFailure(err: unknown, feature: AiUsageFeature): void {
  const code = err instanceof ApiError && err.code ? err.code : 'UNKNOWN';
  if (code === 'AI_DAILY_FEATURE_LIMIT_EXCEEDED') {
    trackEvent(ANALYTICS_EVENTS.AI_USAGE_BLOCKED, params(feature));
  } else {
    trackEvent(ANALYTICS_EVENTS.AI_RUN_FAILED, params(feature, { error_code: code }));
  }
  // 화면의 남은 횟수는 항상 서버 실제값으로 맞춘다(실패 시 복구된 값이 그대로 반영됨)
  void fetchAiUsage();
}
