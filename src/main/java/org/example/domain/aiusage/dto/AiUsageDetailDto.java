package org.example.domain.aiusage.dto;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// 기능 하나(또는 전체) 기준의 오늘 사용 현황.
// limit은 현재 적용 중인 정책의 하루 최대치, remaining은 max(0, limit - used)로 실제 추가 실행 가능한 횟수다.
// basicLimit은 혜택이 끝난 뒤 적용되는 기본 이용권 개수(기본 정책이 적용 중이면 limit과 같다).
@Getter
@RequiredArgsConstructor
public class AiUsageDetailDto {

    private final int used;
    private final int remaining;
    private final int limit;
    private final int basicLimit;
}
