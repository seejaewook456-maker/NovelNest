package org.example.global.ai.exception;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.io.JsonEOFException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import lombok.Getter;
import org.example.global.exception.ErrorCode;

import java.util.stream.Collectors;

// AI 추출 작업 "내부"에서만 쓰는 실패 신호.
// 추출 서비스(파싱·검증·AI 호출 단계)가 이 예외를 던지면 AiExtractionExecutor가 받아서
// ① 예약한 이용권을 해제하고 ② 안전한 정보만 로그로 남긴 뒤 ③ 사용자용 AiExtractionFailedException으로 바꿔 던진다.
// 따라서 이 예외의 내용은 API 응답으로 나가지 않는다.
//
// reason / safeDetail에는 원인 추적용 "안전한" 진단 정보만 담는다:
// 실패 분류, JSON 위치(줄/열), 필드 경로(예: [2].age) 정도이며,
// Jackson 메시지(AI 응답 일부가 인용됨)나 AI 응답 원문, 원고 본문은 담지 않는다.
@Getter
public class AiExtractionFailure extends RuntimeException {

    // 파싱 실패 분류 — 로그 검색·집계용
    public static final String EMPTY_RESPONSE = "EMPTY_RESPONSE";
    public static final String TRUNCATED_JSON = "TRUNCATED_JSON";
    public static final String MALFORMED_JSON = "MALFORMED_JSON";
    public static final String TYPE_MISMATCH = "TYPE_MISMATCH";
    public static final String STRUCTURE_MISMATCH = "STRUCTURE_MISMATCH";
    public static final String MISSING_REQUIRED_FIELD = "MISSING_REQUIRED_FIELD";
    public static final String UNKNOWN_PARSE_ERROR = "UNKNOWN_PARSE_ERROR";
    public static final String AI_CALL_FAILED = "AI_CALL_FAILED";

    private final ErrorCode errorCode;
    private final String reason;
    private final String safeDetail;

    private AiExtractionFailure(ErrorCode errorCode, String reason, String safeDetail, Throwable cause) {
        // 부모 메시지에도 안전한 정보만 넣는다(혹시 로그에 찍히더라도 민감정보가 없도록)
        super(reason + (safeDetail != null ? " (" + safeDetail + ")" : ""), cause);
        this.errorCode = errorCode;
        this.reason = reason;
        this.safeDetail = safeDetail;
    }

    // 응답이 비어 있음(null/공백)
    public static AiExtractionFailure emptyResponse() {
        return new AiExtractionFailure(ErrorCode.AI_RESPONSE_PARSE_FAILED, EMPTY_RESPONSE, null, null);
    }

    // JSON 자체는 읽었지만 null 등 예상한 구조(배열)가 아님
    public static AiExtractionFailure structureMismatch(String detail) {
        return new AiExtractionFailure(ErrorCode.AI_RESPONSE_PARSE_FAILED, STRUCTURE_MISMATCH, detail, null);
    }

    // 필수 필드 누락 — fieldPath 예: "[1].name"
    public static AiExtractionFailure missingField(String fieldPath) {
        return new AiExtractionFailure(ErrorCode.AI_RESPONSE_PARSE_FAILED, MISSING_REQUIRED_FIELD, "field=" + fieldPath, null);
    }

    // OpenAI 호출 실패(타임아웃·연결 실패·5xx·응답 구조 이상 등)
    public static AiExtractionFailure aiCallFailed(Throwable cause) {
        return new AiExtractionFailure(ErrorCode.AI_REQUEST_FAILED, AI_CALL_FAILED, null, cause);
    }

    // Jackson 파싱 예외를 분류한다. 예외 메시지는 쓰지 않고 예외 종류·위치·필드 경로만 사용한다.
    public static AiExtractionFailure fromParseException(Exception e) {
        String reason;
        // 타입이 지정된 역직렬화 중 문법 오류가 나면 Jackson이 JsonMappingException으로 한 번 감싸므로
        // (예: 잘린 응답 → JsonMappingException(cause=JsonEOFException)) 원인 체인까지 확인한다.
        if (hasCause(e, JsonEOFException.class)) {
            // 닫는 괄호 전에 입력이 끝남 — 응답이 중간에 잘린 경우(토큰 한도 초과 등)
            reason = TRUNCATED_JSON;
        } else if (e instanceof InvalidFormatException) {
            // 예: age에 "스무 살" 같은 문자열 — 필드 타입 불일치
            reason = TYPE_MISMATCH;
        } else if (e instanceof MismatchedInputException) {
            // 예: 배열 대신 객체, 문자열 대신 객체 — 구조 불일치
            reason = STRUCTURE_MISMATCH;
        } else if (hasCause(e, JsonParseException.class)) {
            // 문법 오류(따옴표·콤마·잘못된 토큰 등)
            reason = MALFORMED_JSON;
        } else {
            reason = UNKNOWN_PARSE_ERROR;
        }
        return new AiExtractionFailure(ErrorCode.AI_RESPONSE_PARSE_FAILED, reason, describe(e), e);
    }

    // 예외 자신 또는 원인 체인 중에 해당 타입이 있는지
    private static boolean hasCause(Throwable e, Class<? extends Throwable> type) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }

    // 위치와 필드 경로만 문자열로 만든다(메시지 원문 미사용)
    private static String describe(Exception e) {
        StringBuilder sb = new StringBuilder("exception=").append(e.getClass().getSimpleName());
        if (e instanceof JsonProcessingException jpe) {
            JsonLocation loc = jpe.getLocation();
            if (loc != null) {
                sb.append(", line=").append(loc.getLineNr()).append(", column=").append(loc.getColumnNr());
            }
        }
        if (e instanceof JsonMappingException jme && !jme.getPath().isEmpty()) {
            String path = jme.getPath().stream()
                    .map(ref -> ref.getFieldName() != null ? "." + ref.getFieldName() : "[" + ref.getIndex() + "]")
                    .collect(Collectors.joining());
            sb.append(", path=").append(path);
        }
        return sb.toString();
    }
}
