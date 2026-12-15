package org.example.global.ai.exception;

import lombok.Getter;
import org.example.global.exception.BusinessException;
import org.example.global.exception.ErrorCode;

// 사용자에게 응답으로 나가는 AI 추출 실패 예외.
// 메시지는 ErrorCode의 안내 문구만 사용하며, usageRestored는 "이번 요청에 예약했던 이용권을
// 실제로 되돌렸는지"를 뜻한다 — 프론트엔드는 이 값이 true일 때만 "이용권이 차감되지 않았습니다"를 보여준다.
@Getter
public class AiExtractionFailedException extends BusinessException {

    private final boolean usageRestored;

    public AiExtractionFailedException(ErrorCode errorCode, boolean usageRestored) {
        super(errorCode);
        this.usageRestored = usageRestored;
    }
}
