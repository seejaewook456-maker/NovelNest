package org.example.domain.aiusage.enums;

// 하루 이용권 정책 종류. 정책별 개수는 AiUsageLimitProperties, 적용 판단은 AiUsagePolicyResolver에 있다.
public enum AiUsagePolicyType {

    BASIC,   // 기본 이용권
    WELCOME  // 신규 가입자 혜택 기간 이용권
}
