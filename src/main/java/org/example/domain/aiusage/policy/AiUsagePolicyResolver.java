package org.example.domain.aiusage.policy;

import lombok.RequiredArgsConstructor;
import org.example.domain.aiusage.config.AiUsageLimitProperties;
import org.example.domain.aiusage.enums.AiFeatureType;
import org.example.domain.aiusage.enums.AiUsagePolicyType;
import org.example.domain.user.entity.User;
import org.example.domain.user.policy.WelcomeBenefitPolicy;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

// "이 사용자에게 지금 어떤 이용권 정책을 적용하는가"를 판단하는 유일한 곳.
// 이용권 조회 API와 실제 AI 실행 제한이 모두 이 클래스를 거치므로 화면 표시와 실제 허용 횟수가 어긋나지 않는다.
//
// 요청 시점마다 혜택 종료 시각과 비교하므로, 혜택이 끝날 때 사용자를 일괄 변경하는 스케줄러가 필요 없다.
// 향후 유료 구독 등이 생기면 AiUsagePolicyType과 한도 설정을 추가하고 resolve()에 우선순위만 더하면 된다.
@Component
@RequiredArgsConstructor
public class AiUsagePolicyResolver {

    private final AiUsageLimitProperties limitProperties;
    private final WelcomeBenefitPolicy welcomeBenefitPolicy;

    public AiUsagePolicyType resolve(User user, LocalDateTime nowInSeoul) {
        return welcomeBenefitPolicy.isActive(user, nowInSeoul)
                ? AiUsagePolicyType.WELCOME
                : AiUsagePolicyType.BASIC;
    }

    public int limitOf(AiUsagePolicyType policy, AiFeatureType featureType) {
        AiUsageLimitProperties.DailyLimit limits = switch (policy) {
            case BASIC -> limitProperties.getBasic();
            case WELCOME -> limitProperties.getWelcome();
        };
        return switch (featureType) {
            case EPISODE_SUMMARY -> limits.getSummary();
            case CONFLICT_DETECTION -> limits.getConflict();
            case CHARACTER_EXTRACTION -> limits.getCharacter();
            case WORLDVIEW_EXTRACTION -> limits.getWorldview();
            case AI_CHAT -> limits.getChat();
        };
    }
}
