package org.example.domain.aiusage.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.domain.aiusage.dto.AiDailyUsageResponseDto;
import org.example.domain.aiusage.dto.AiUsageDetailDto;
import org.example.domain.aiusage.dto.WelcomeBenefitDto;
import org.example.domain.aiusage.enums.AiUsagePolicyType;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.time.LocalDate;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;

// 프론트엔드가 의존하는 JSON 필드 이름 고정 — 기존 필드(used/remaining/limit 등)가 사라지면 이전 프론트가 깨진다.
class AiDailyUsageResponseJsonTest {

    private final ObjectMapper objectMapper = Jackson2ObjectMapperBuilder.json().build();

    @Test
    void 기존_필드를_유지하면서_정책과_혜택_정보를_추가로_내려준다() {
        AiUsageDetailDto detail = new AiUsageDetailDto(4, 6, 10, 3);
        JsonNode json = objectMapper.valueToTree(new AiDailyUsageResponseDto(
                LocalDate.of(2026, 12, 28), "Asia/Seoul", OffsetDateTime.parse("2026-12-29T00:00:00+09:00"),
                AiUsagePolicyType.WELCOME,
                new WelcomeBenefitDto(true, OffsetDateTime.parse("2026-12-28T00:00:00+09:00"),
                        OffsetDateTime.parse("2027-01-27T00:00:00+09:00"), 30),
                detail, detail, detail, detail, detail));

        assertThat(json.fieldNames()).toIterable().containsExactlyInAnyOrder("usageDate", "timezone", "nextResetAt",
                "policy", "welcomeBenefit", "summary", "conflict", "character", "worldview", "chat");
        assertThat(json.get("welcomeBenefit").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("active", "startedAt", "expiresAt", "remainingDays");
        assertThat(json.get("summary").fieldNames()).toIterable()
                .containsExactlyInAnyOrder("used", "remaining", "limit", "basicLimit");
        assertThat(json.get("policy").asText()).isEqualTo("WELCOME");
    }
}
