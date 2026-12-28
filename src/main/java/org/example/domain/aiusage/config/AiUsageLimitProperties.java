package org.example.domain.aiusage.config;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

// 정책별·기능별 하루 이용권 개수(application.yml의 app.ai.usage.policy.*). 개수는 이 클래스 한 곳에서만 관리한다.
// 환경변수(AI_BASIC_DAILY_*_LIMIT / AI_WELCOME_DAILY_*_LIMIT)로 조정할 수 있고, 없으면 여기 적힌 기본값을 쓴다.
// 전체 합계 제한은 두지 않고 기능별 제한만 적용한다.
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.ai.usage.policy")
public class AiUsageLimitProperties {

    // 기본 이용권
    private DailyLimit basic = new DailyLimit(3, 3, 3, 3, 5);
    // 신규 가입자 혜택 기간 이용권 — 기본에 더하는 값이 아니라 혜택 기간의 하루 최대치 자체다
    private DailyLimit welcome = new DailyLimit(10, 10, 10, 10, 20);

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DailyLimit {
        private int summary;
        private int conflict;
        private int character;
        private int worldview;
        private int chat;
    }
}
