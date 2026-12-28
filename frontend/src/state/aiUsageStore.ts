import { getDailyAiUsage } from '../api/aiUsageApi';
import type { AiDailyUsage } from '../types/aiUsage';
import { getCurrentUserKey, isLoggedIn } from '../utils/token';

// AI 사용량은 회차 상세 페이지의 AI 도구 박스와 AiChatPanel(작품 상세/회차 작성/회차 수정 3곳)이
// 동시에 화면에 보일 수 있다. 각자 useAiDailyUsage()를 호출해도 중복 조회하지 않고, 한쪽에서
// AI 기능을 실행해 갱신하면 다른 곳도 즉시 최신값을 보도록 sessionExpired.ts와 같은 방식의
// 모듈 단위 pub-sub 저장소로 값을 공유한다.
//
// 다시 조회하는 시점: 화면 진입/이동(30초 이상 지난 값일 때), AI 실행 직후, 브라우저 탭 복귀,
// 그리고 서버가 알려준 충전 시각(nextResetAt) 1회. 주기적인 폴링은 하지 않는다.
// 혜택 종료 시각도 항상 KST 00:00이라 충전 시각 타이머 하나로 함께 처리된다.
type Listener = () => void;

export interface AiUsageState {
  usage: AiDailyUsage | null;
  loading: boolean;
  error: string | null;
}

const EMPTY_STATE: AiUsageState = { usage: null, loading: false, error: null };
const STALE_MS = 30_000;
const RESET_MARGIN_MS = 5_000;
const MIN_TIMER_MS = 60_000;

let state: AiUsageState = EMPTY_STATE;
// 이 값을 조회한 사용자 — 로그아웃 후 다른 계정으로 로그인했을 때 이전 사용자의 값을 보여주지 않기 위함
let ownerKey: string | null = null;
let fetchedAt = 0;
let inFlight: Promise<void> | null = null;
let refetchRequested = false;
let resetTimer: ReturnType<typeof setTimeout> | null = null;
// 충전 시각이 지났다고 판단해 조회했지만 서버는 아직 어제인 횟수(PC 시계가 빠른 경우) — 재조회 간격을 늘리는 데 쓴다
let earlyResets = 0;
const listeners = new Set<Listener>();

const setState = (next: Partial<AiUsageState>): void => {
  state = { ...state, ...next };
  listeners.forEach((listener) => listener());
};

export const getAiUsageState = (): AiUsageState =>
  ownerKey === getCurrentUserKey() ? state : EMPTY_STATE;

const isPastReset = (usage: AiDailyUsage): boolean => Date.now() >= Date.parse(usage.nextResetAt);

const clearResetTimer = (): void => {
  if (resetTimer) clearTimeout(resetTimer);
  resetTimer = null;
};

// 다음 충전 시각에 한 번만 다시 조회하도록 예약한다(구독 중인 화면이 있을 때만).
const scheduleReset = (): void => {
  clearResetTimer();
  if (listeners.size === 0 || !state.usage) return;
  const untilReset = Date.parse(state.usage.nextResetAt) - Date.now() + RESET_MARGIN_MS;
  const minDelay = MIN_TIMER_MS * 2 ** Math.min(earlyResets, 6);
  resetTimer = setTimeout(() => void load(true), Math.max(untilReset, minDelay));
};

// background: 사용자가 실행한 동작이 아닌 자동 재조회. 실패해도 아직 유효한(충전 시각 전) 기존 값은 유지해,
// 탭을 옮겼다 돌아온 순간의 일시적인 네트워크 오류로 버튼이 잠기지 않게 한다. 실제 제한은 서버가 검사한다.
const load = (background: boolean): Promise<void> => {
  if (inFlight) {
    // 진행 중인 조회는 방금 끝난 AI 실행 결과를 반영하지 못했을 수 있으므로, 끝난 뒤 한 번 더 조회한다
    if (!background) refetchRequested = true;
    return inFlight;
  }

  const requestOwner = getCurrentUserKey();
  if (ownerKey !== requestOwner) {
    ownerKey = requestOwner;
    state = EMPTY_STATE;
    fetchedAt = 0;
    earlyResets = 0;
  }

  setState({ loading: true, error: null });
  inFlight = getDailyAiUsage()
    .then((usage) => {
      if (getCurrentUserKey() !== requestOwner) return;
      earlyResets = isPastReset(usage) ? earlyResets + 1 : 0;
      fetchedAt = Date.now();
      setState({ usage, loading: false, error: null });
    })
    .catch((err) => {
      if (getCurrentUserKey() !== requestOwner) return;
      if (background && state.usage && !isPastReset(state.usage)) {
        setState({ loading: false, error: null });
        return;
      }
      setState({
        usage: null,
        loading: false,
        error:
          err instanceof Error
            ? err.message
            : '사용 가능 횟수를 불러오지 못했습니다. 잠시 후 다시 시도해주세요.',
      });
    })
    .then(() => {
      inFlight = null;
      const again = refetchRequested || getCurrentUserKey() !== requestOwner;
      refetchRequested = false;
      if (again && listeners.size > 0 && isLoggedIn()) return load(false);
      scheduleReset();
    });

  return inFlight;
};

// AI 실행 성공/실패 직후 등, 최신값을 강제로 다시 가져와야 할 때 호출한다.
// 동시에 여러 곳에서 호출돼도 진행 중인 요청 하나만 공유한다.
export const fetchAiUsage = (): Promise<void> => load(false);

// 방금 조회한 값이면 재사용하고, 없거나 오래됐거나 충전 시각이 지났으면 새로 조회한다.
export const ensureAiUsageLoaded = (): void => {
  const { usage } = getAiUsageState();
  if (usage && !isPastReset(usage) && Date.now() - fetchedAt < STALE_MS) return;
  void load(true);
};

const handleVisibilityChange = (): void => {
  if (document.visibilityState === 'visible' && isLoggedIn()) ensureAiUsageLoaded();
};

export const subscribeAiUsage = (listener: Listener): (() => void) => {
  if (listeners.size === 0) {
    document.addEventListener('visibilitychange', handleVisibilityChange);
  }
  listeners.add(listener);
  if (!resetTimer) scheduleReset();
  return () => {
    listeners.delete(listener);
    if (listeners.size === 0) {
      document.removeEventListener('visibilitychange', handleVisibilityChange);
      clearResetTimer();
    }
  };
};
