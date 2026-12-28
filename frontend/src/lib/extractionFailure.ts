import { ApiError } from '../api/fetchWithAuth';

// AI 기능 실패 응답을 화면 안내용 정보로 바꾸는 순수 함수 모음

// 사용자가 "다시 실행"으로 해결할 수 있는 AI 실패 코드(백엔드 ErrorCode와 동일)
const RETRYABLE_EXTRACTION_CODES = ['AI_RESPONSE_PARSE_FAILED', 'AI_REQUEST_FAILED'];

export interface ExtractionFailure {
  // 백엔드가 내려준 안내 문구(내부 오류 정보 없음)
  message: string;
  // 서버가 이번 요청의 이용권을 실제로 되돌렸을 때만 true
  usageRestored: boolean;
}

// API 오류가 "다시 실행 가능한 추출 실패"면 안내 정보로 바꾸고, 아니면(이용권 소진·권한 없음 등) null
export function toExtractionFailure(err: unknown): ExtractionFailure | null {
  if (!(err instanceof ApiError) || !err.code || !RETRYABLE_EXTRACTION_CODES.includes(err.code)) {
    return null;
  }
  const data = err.data as { usageRestored?: unknown } | undefined;
  return {
    message: err.message,
    usageRestored: data?.usageRestored === true,
  };
}

// 요약·충돌 감지·챗봇처럼 한 줄 오류 문구로 안내하는 화면용.
// 서버가 이용권을 되돌렸다고 확인해 준 경우에만 미차감 안내를 덧붙인다.
export function toAiErrorMessage(err: unknown, fallback: string): string {
  const failure = toExtractionFailure(err);
  if (failure?.usageRestored) {
    return `${failure.message} 이번 요청에 대한 이용권은 차감되지 않았습니다.`;
  }
  return err instanceof Error ? err.message : fallback;
}
