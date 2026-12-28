import { useState, useEffect, type ChangeEvent } from 'react';
import Button from './Button';

const CONFIRM_PHRASE = '삭제하겠습니다';

interface ConfirmDeleteModalProps {
  isOpen: boolean;
  title: string;
  description: string;
  onConfirm: () => Promise<void>;
  onCancel: () => void;
  isLoading?: boolean;
  error?: string;
  // 확인 문구 입력 요구 여부. 하위 데이터까지 지워지는 작품/회차 등은 기본값(true)을 쓰고,
  // 인물/세계관 설정처럼 항목 하나만 지우는 경우에는 false로 버튼 확인만 받는다.
  requirePhrase?: boolean;
}

export default function ConfirmDeleteModal({
  isOpen,
  title,
  description,
  onConfirm,
  onCancel,
  isLoading = false,
  error = '',
  requirePhrase = true,
}: ConfirmDeleteModalProps) {
  const [confirmText, setConfirmText] = useState('');

  // 모달이 닫힐 때 입력값 초기화
  useEffect(() => {
    if (!isOpen) setConfirmText('');
  }, [isOpen]);

  if (!isOpen) return null;

  const canDelete = (!requirePhrase || confirmText === CONFIRM_PHRASE) && !isLoading;

  return (
    <div
      className="modal-overlay"
      onClick={onCancel}
      onKeyDown={(e) => {
        // 문구 입력이 없는 간단 확인 모달은 브라우저 기본 확인 창처럼 Esc로도 닫을 수 있게 한다
        if (!requirePhrase && !isLoading && e.key === 'Escape') onCancel();
      }}
    >
      <div className="modal-box" onClick={(e) => e.stopPropagation()}>
        <h2 className="modal-title">{title}</h2>
        <p className="modal-description">{description}</p>

        {requirePhrase && (
          <div className="modal-confirm-section">
            <p className="modal-confirm-label">
              삭제를 계속하려면 아래 문구를 정확히 입력하세요.
            </p>
            <p className="modal-confirm-phrase">{CONFIRM_PHRASE}</p>
            <input
              className="modal-confirm-input"
              type="text"
              value={confirmText}
              onChange={(e: ChangeEvent<HTMLInputElement>) => setConfirmText(e.target.value)}
              placeholder={CONFIRM_PHRASE}
              autoFocus
              disabled={isLoading}
            />
          </div>
        )}

        {error && <p className="error-message">{error}</p>}

        <div className="modal-actions">
          {/* 입력창이 없을 때는 취소 버튼에 포커스를 둬 Enter로 바로 삭제되는 실수를 막는다 */}
          <Button variant="secondary" onClick={onCancel} disabled={isLoading} autoFocus={!requirePhrase}>
            취소
          </Button>
          <Button variant="danger" onClick={onConfirm} disabled={!canDelete}>
            {isLoading ? '삭제 중...' : '삭제'}
          </Button>
        </div>
      </div>
    </div>
  );
}
