package org.example.domain.aiusage.dto;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.time.OffsetDateTime;

// 신규 가입자 혜택 상태. 혜택이 끝난 뒤에도 과거 기간(startedAt/expiresAt)은 그대로 내려가므로
// 안내문 표시 여부는 반드시 active로 판단해야 한다. 혜택 정보가 없는 계정은 두 시각이 null이다.
@Getter
@RequiredArgsConstructor
public class WelcomeBenefitDto {

    private final boolean active;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime expiresAt; // 이 시각은 혜택에 포함되지 않는다
    private final int remainingDays;        // 오늘 포함(마지막 날 1, 종료 후 0)
}
