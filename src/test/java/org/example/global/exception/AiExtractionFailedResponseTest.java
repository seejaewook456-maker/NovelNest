package org.example.global.exception;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.global.ai.exception.AiExtractionFailedException;
import org.example.global.common.ApiResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

// AI 추출 실패가 사용자에게 어떤 JSON으로 나가는지 검증한다 — 안내 문구·오류 코드·이용권 복구 여부만 담겨야 한다.
class AiExtractionFailedResponseTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void 파싱_실패_응답은_코드와_안내문구와_이용권_복구_여부만_담는다() throws Exception {
        ResponseEntity<ApiResponse> res = handler.handleAiExtractionFailedException(
                new AiExtractionFailedException(ErrorCode.AI_RESPONSE_PARSE_FAILED, true));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        JsonNode body = objectMapper.readTree(objectMapper.writeValueAsString(res.getBody()));
        assertThat(body.get("success").asBoolean()).isFalse();
        assertThat(body.get("code").asText()).isEqualTo("AI_RESPONSE_PARSE_FAILED");
        assertThat(body.get("message").asText())
                .isEqualTo("AI 추출 결과를 처리하는 중 일시적인 문제가 발생했습니다. 다시 실행해 주세요.");
        assertThat(body.get("data").get("usageRestored").asBoolean()).isTrue();
    }

    @Test
    void 이용권_복구에_실패했으면_usageRestored는_false다() throws Exception {
        ResponseEntity<ApiResponse> res = handler.handleAiExtractionFailedException(
                new AiExtractionFailedException(ErrorCode.AI_REQUEST_FAILED, false));

        JsonNode body = objectMapper.readTree(objectMapper.writeValueAsString(res.getBody()));
        assertThat(body.get("code").asText()).isEqualTo("AI_REQUEST_FAILED");
        assertThat(body.get("data").get("usageRestored").asBoolean()).isFalse();
    }
}
