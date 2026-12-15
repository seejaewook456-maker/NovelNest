import type { ExtractionFailure } from '../lib/extractionFailure';

interface ExtractionFailureNoticeProps {
  failure: ExtractionFailure;
  onRetry: () => void;
  retryDisabled: boolean;
}

// 등장인물/세계관 추출 실패 안내 — 기존 오류 문구 스타일(.error-message, .link-button)을 그대로 사용한다.
// 이용권 미차감 문구는 서버가 복구를 확인해 준 경우(usageRestored)에만 보여준다.
export default function ExtractionFailureNotice({ failure, onRetry, retryDisabled }: ExtractionFailureNoticeProps) {
  return (
    <div className="error-message" role="alert">
      <strong>추출에 실패했어요.</strong>
      <br />
      {failure.message}
      {failure.usageRestored && (
        <>
          <br />
          이번 요청에 대한 이용권은 차감되지 않았습니다.
        </>
      )}{' '}
      <button type="button" className="link-button" onClick={onRetry} disabled={retryDisabled}>
        다시 실행
      </button>
    </div>
  );
}
