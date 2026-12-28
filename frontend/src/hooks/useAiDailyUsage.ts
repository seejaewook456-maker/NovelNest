import { useEffect, useSyncExternalStore } from 'react';
import { useLocation } from 'react-router-dom';
import {
  ensureAiUsageLoaded,
  getAiUsageState,
  subscribeAiUsage,
} from '../state/aiUsageStore';
import type { AiDailyUsage } from '../types/aiUsage';

interface UseAiDailyUsageResult {
  usage: AiDailyUsage | null;
  loading: boolean;
  error: string | null;
}

// AI 사용량 조회 공통 훅 — 회차 상세 페이지(AI 도구 4종)와 AiChatPanel(3개 페이지)이 모두 이 훅
// 하나만 사용한다. 내부적으로 aiUsageStore를 구독하므로, 여러 컴포넌트가 동시에 마운트돼 있어도
// 조회는 한 번만 일어나고, 한 곳에서 AI 실행 후 갱신하면(lib/aiUsageReporting) 전부 같은 최신값으로 동시에 갱신된다.
export function useAiDailyUsage(): UseAiDailyUsageResult {
  const state = useSyncExternalStore(subscribeAiUsage, getAiUsageState);

  const { pathname } = useLocation();

  // 컴포넌트가 유지된 채 다른 회차/작품으로 이동한 경우에도 오래된 값이면 다시 조회한다
  useEffect(() => {
    ensureAiUsageLoaded();
  }, [pathname]);

  return state;
}
