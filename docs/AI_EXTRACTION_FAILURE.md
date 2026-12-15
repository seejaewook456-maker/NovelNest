# AI 추출(등장인물 / 세계관 설정) 실패 처리와 이용권 차감 개선

작업일: 2026-12-15
대상: `POST /api/episodes/{episodeId}/character-extraction`, `POST /api/episodes/{episodeId}/world-setting-extraction`

## 1. 기존 문제와 원인

### 1.1 내부 오류 메시지가 화면에 노출되던 원인

- 두 서비스의 `parseJson`이 파싱에 실패하면 `IllegalArgumentException("AI 응답 파싱에 실패했습니다. 다시 시도해 주세요. 원인: " + e.getMessage())`를 던졌습니다.
  - `e.getMessage()`는 Jackson 내부 메시지라서 AI 응답 일부, 내부 DTO 클래스의 전체 이름, 소스 위치가 들어 있었습니다.
- `GlobalExceptionHandler`는 `IllegalArgumentException`을 400으로 응답하면서 이 메시지를 `message`에 그대로 담았습니다.
- 프론트(`EpisodeDetailPage`)는 `err.message`를 그대로 `<p className="error-message">`에 표시했습니다.
- OpenAI 호출 실패도 `OpenAiService`가 `"AI 요약 생성 중 오류가 발생했습니다: " + e.getMessage()`로 같은 경로를 거쳐 노출됐습니다. 추출 기능인데 문구가 "요약"인 문제도 있었습니다.

### 1.2 실패해도 이용권이 차감되던 원인

- `aiUsageService.checkAndIncrement()`는 OpenAI 호출 **전에** `REQUIRES_NEW` 트랜잭션으로 즉시 커밋됩니다.
- 이 구조는 "OpenAI 요청 이후 실패해도 복구하지 않는다"는 기존 정책에 따른 의도된 설계였습니다. 그래서 OpenAI 실패, 타임아웃, 파싱 실패가 나도 1회가 차감됐습니다.
- 프론트는 실패한 뒤 사용량을 다시 조회하므로 화면에는 차감된 값이 정확하게 표시되고 있었습니다(낙관적 차감 로직은 없었음).

### 1.3 기타

- 필수 필드 검증이 없어서 이름이나 제목이 없는 후보도 검토 화면으로 전달됐습니다.
- 세계관 파싱 실패 로그에 Jackson 메시지(응답 일부 포함)가 WARN으로 기록됐고, DEBUG 레벨에서는 응답 원문 전체가 기록됐습니다.
- 추출 API는 DB에 아무것도 저장하지 않습니다(후보만 반환하고, 저장은 사용자가 검토한 뒤 별도 CRUD API로 함). 그래서 추출 실패로 기존 등장인물이나 세계관 데이터가 바뀌거나 일부만 저장될 위험은 처음부터 없습니다.

## 2. 변경된 구조

### 2.1 실행 흐름 (`AiExtractionExecutor`)

```
1. 사용자 인증 / 회차 소유권 검증                      (기존과 동일, 실패 시 이용권 영향 없음)
2. 같은 사용자·기능·회차의 추출이 진행 중이면 거절      → 409 AI_EXTRACTION_IN_PROGRESS (이용권 영향 없음)
3. 분당 Rate Limit 검사·기록                            (기존 정책 유지, 실제 AI 요청 시도 기록이므로 되돌리지 않음)
4. 이용권 1회 예약 — 원자적 조건부 UPDATE(count < limit)   → 부족하면 429 (기존과 동일)
5. OpenAI 호출 → 파싱 → 필수 필드 검증 → 결과 생성
6-a. 성공: 예약이 그대로 사용량으로 확정됨 (정확히 1회 차감)
6-b. 실패: 예약 해제 — 조건부 UPDATE(count > 0) → 안전한 오류 응답 + usageRestored
```

- 예약과 해제는 각각 짧은 `REQUIRES_NEW` 트랜잭션입니다. OpenAI 응답을 기다리는 동안 사용량 행을 잠그지 않습니다.
- 예약 영수증(`AiUsageReservation`)에는 예약 당시 날짜를 저장합니다. 처리 중 자정이 지나도 예약한 날짜의 사용량을 되돌립니다.
- 예약 영수증의 `AtomicBoolean`으로 **같은 예약을 두 번 해제하지 않습니다**(중복 복구 방지). 해제 조건 `count > 0`이 **음수를 막습니다**.
- 해제 자체가 실패하면(DB 장애 등) 1회가 차감된 채로 남습니다. 이때는 `usageRestored=false`를 응답해 사용자에게 "미차감"이라고 안내하지 않습니다. 로그에는 ERROR로 기록합니다.
- 예상하지 못한 서버 오류(후처리 중 예외)도 이용권을 해제합니다. 원래 예외는 기존 전역 처리(500, 고정 문구, Sentry)를 그대로 따릅니다.

### 2.2 왜 "응답 후 차감"이 아니라 "예약 → 확정/해제"인가

AI 응답을 받은 뒤에 차감하면, 1회 남은 사용자가 동시에 3번 요청했을 때 3번 모두 검사를 통과하고 OpenAI가 3번 호출됩니다(한도 초과). 예약 방식은 실행 전에 기존의 원자적 조건부 UPDATE로 자리를 확보하기 때문에 동시 요청에서도 한도를 넘지 않습니다. 결과적으로 사용자가 최종적으로 차감되는 것은 성공한 요청뿐입니다.

### 2.3 파싱 실패 감지와 정상 빈 결과 구분

| 상황 | 처리 | 로그 reason |
|---|---|---|
| `[]`, 코드블록으로 감싼 `[]` | **정상 성공**(후보 0개, 이용권 1회 차감) | 없음 |
| 빈 문자열이나 공백 | 파싱 실패 | `EMPTY_RESPONSE` |
| 중간에 잘린 JSON | 파싱 실패 | `TRUNCATED_JSON` |
| 문법 오류, JSON이 아닌 텍스트 | 파싱 실패 | `MALFORMED_JSON` |
| 필드 타입 불일치(예: age에 문자열) | 파싱 실패 | `TYPE_MISMATCH` |
| 배열이 아닌 객체, `null` | 파싱 실패 | `STRUCTURE_MISMATCH` |
| 배열에 `null` 항목, 신규 인물의 `name` 누락, 신규 설정의 `title`·`content` 누락 | 파싱 실패(**응답 전체**) | `MISSING_REQUIRED_FIELD` |
| OpenAI 호출 실패(타임아웃, 연결, 5xx, 응답 구조 이상) | AI 요청 실패 | `AI_CALL_FAILED` |

- 후보 하나라도 잘못되면 응답 전체를 실패로 처리합니다. 실패한 응답의 일부가 정상 결과로 보이지 않게 하기 위해서입니다.
- 기존의 관대한 처리는 그대로 유지합니다.
  - 잘못된 이스케이프(`\'`) 허용
  - 괄호 짝 복구 후 재시도
  - 알 수 없는 분류는 ETC로 처리
- 데이터를 보정하는 경우는 다음 두 가지뿐입니다. 둘 다 대상이 확정된 경우에만 적용합니다.
  - 기존 인물로 매칭된 후보에 이름이 없으면 DB의 이름으로 채웁니다.
  - 신규 설정에 분류가 없으면 ETC로 채웁니다.

## 3. 오류 코드와 응답

| ErrorCode | HTTP | 메시지 |
|---|---|---|
| `AI_RESPONSE_PARSE_FAILED` (신규) | 500 | AI 추출 결과를 처리하는 중 일시적인 문제가 발생했습니다. 다시 실행해 주세요. |
| `AI_REQUEST_FAILED` (신규) | 500 | AI 서버와 통신하는 중 일시적인 문제가 발생했습니다. 다시 실행해 주세요. |
| `AI_EXTRACTION_IN_PROGRESS` (신규) | 409 | 이미 같은 추출이 진행 중입니다. 완료된 후 다시 실행해 주세요. |

```json
{
  "success": false,
  "code": "AI_RESPONSE_PARSE_FAILED",
  "message": "AI 추출 결과를 처리하는 중 일시적인 문제가 발생했습니다. 다시 실행해 주세요.",
  "data": { "usageRestored": true }
}
```

- 상태 코드를 500으로 정한 이유:
  - 사용자 요청의 잘못이 아니라 서버 측 실패이기 때문입니다.
  - 기존의 외부 서비스 실패 코드(`EMAIL_SEND_FAILED`)와 규칙을 맞췄습니다.
  - 502/504는 리버스 프록시가 응답 본문을 자체 오류 페이지로 바꿀 수 있어서 피했습니다.
  - 프론트의 `fetchWithAuth`는 5xx를 Sentry로 수집하므로 실패 빈도도 모니터링됩니다.
- 응답에는 Java 예외 메시지, Jackson 메시지, 스택 트레이스, 클래스명, OpenAI 오류 원문, AI 응답 원문, 프롬프트, 원고가 **포함되지 않습니다**.
- 구현 클래스:
  - `AiExtractionFailure`: 내부 전용 실패 신호이며 응답으로 나가지 않습니다.
  - `AiExtractionFailedException`: 사용자용 예외이며 `BusinessException`을 상속합니다.
  - `GlobalExceptionHandler.handleAiExtractionFailedException`

## 4. 서버 로그

```
WARN  AI extraction failed. feature=CHARACTER_EXTRACTION, requestId=33d2390d, userId=1, novelId=10, episodeId=100,
      code=AI_RESPONSE_PARSE_FAILED, reason=TRUNCATED_JSON,
      detail=exception=JsonMappingException, line=1, column=22, path=[0],
      causeType=com.fasterxml.jackson.databind.JsonMappingException, usageRestored=true
INFO  AI extraction succeeded. feature=..., requestId=..., usage=CONSUMED
ERROR AI usage release failed. requestId=..., ...            ← 해제 실패 시
```

- 기록하는 정보: 기능, 시각(로그 타임스탬프), 사용자·작품·회차 ID, 요청 식별자(로그 전용 8자리), 오류 코드, 실패 분류, 예외 타입, JSON 위치와 필드 경로, 이용권 복구 결과
- 기록하지 않는 정보: Jackson 메시지 원문, AI 응답 원문, 원고, 프롬프트, 토큰
  - 세계관 파싱 재시도 로그의 `firstError.getMessage()`는 예외 타입으로 바꿨고, DEBUG 원문 로그는 제거했습니다.
- OpenAI 호출 실패의 원본 예외는 기존대로 `OpenAiService`가 ERROR 로그와 Sentry로 기록합니다(변경 없음).
- 성공과 실패가 모두 로그에 남으므로 실제 AI 호출 시도 횟수와 실패 기록을 추적할 수 있습니다. 분당 Rate Limit 기록(`ai_request_logs`)도 실패 시 되돌리지 않습니다.

## 5. 프론트엔드

- `ApiError`에 실패 응답의 `data`를 담는 필드를 추가했습니다(`fetchWithAuth.ts`, 기존 호출부와 호환).
- `lib/extractionFailure.ts`: 코드가 `AI_RESPONSE_PARSE_FAILED` 또는 `AI_REQUEST_FAILED`이면 "다시 실행 가능한 실패"로 판단합니다.
- `components/ExtractionFailureNotice.tsx`: 기존 `.error-message`와 `.link-button` 스타일을 재사용하므로 라이트·다크 모드와 반응형이 유지됩니다.
  ```
  추출에 실패했어요.
  AI 추출 결과를 처리하는 중 일시적인 문제가 발생했습니다. 다시 실행해 주세요.
  이번 요청에 대한 이용권은 차감되지 않았습니다.      ← data.usageRestored === true 일 때만
  [다시 실행]
  ```
- 다시 실행(`EpisodeDetailPage`):
  - 기존 추출 핸들러를 같은 회차로 다시 호출합니다. 새로고침이나 자동 재시도는 하지 않습니다.
  - 실행 중이거나 이용권이 소진되면 버튼을 비활성화합니다.
  - `useRef`로 리렌더 전에 연달아 들어온 클릭까지 차단합니다.
  - 재실행을 시작할 때 기존 오류 안내를 지웁니다. 다시 실패하면 같은 안내가 다시 표시됩니다.
- 이용권 표시: 성공과 실패 모두 서버의 실제 값을 다시 조회합니다(기존 동작). 실패하면 복구된 값이 그대로 표시되고, 새로고침해도 서버 값과 일치합니다.
- 그 밖의 오류(이용권 소진 429, 진행 중 409, 권한 오류 등)는 기존처럼 서버 메시지를 그대로 표시합니다.
- 회차 본문, 편집 상태, 스크롤에는 접근하지 않습니다. 추출 섹션의 오류 영역만 바뀝니다.

## 6. 동시 요청과 중복 요청

| 상황 | 처리 |
|---|---|
| 이용권 1회 남은 상태에서 동시 요청 | 원자적 예약으로 1건만 통과하고 나머지는 429. 통과한 요청이 실패하면 해제됨 |
| 중복 클릭 | 프론트: 버튼 비활성화와 `useRef` 가드 / 백엔드: 같은 사용자·기능·회차가 진행 중이면 409 (이용권과 분당 기록 모두 건드리지 않음) |
| 같은 예약을 중복 해제 | `AtomicBoolean`으로 두 번째 해제는 DB를 건드리지 않음 |
| 처리 중 서버 프로세스 강제 종료 | 해제 코드가 실행되지 않아 1회가 차감된 채 남음(기존 동작과 같은 수준, 아래 한계 참고) |
| 서버는 성공했지만 네트워크 문제로 프론트가 응답을 못 받음 | 1회 차감(정상 성공으로 처리). 사용자가 다시 실행하면 새 요청으로 다시 차감됨(아래 한계 참고) |

**한계**
- 진행 중 요청 차단은 서버 인스턴스 메모리 기준입니다. 현재 운영 구성(`docker-compose`의 app 1대)에서는 충분합니다. 인스턴스를 늘리면 인스턴스 간 중복은 막지 못하지만, 예약 덕분에 한도를 넘는 일은 여전히 없습니다.
- 응답 유실에 따른 재차감을 막으려면 요청 식별 키(Idempotency-Key)와 결과 캐시가 필요합니다. 프로젝트에 요청 식별 구조가 없어 이번 작업에서는 도입하지 않았습니다.

## 7. 다른 AI 기능에 대한 영향

- 회차 요약, 설정 충돌 감지, 작품 챗봇: `checkAndIncrement`, `OpenAiService`, 프롬프트 모두 **변경 없음**.
  - `checkAndIncrement`는 내부 로직을 private 메서드로 분리했을 뿐 동작이 같습니다. 기존 `AiUsageServiceIntegrationTest`가 통과했습니다.
- 등장인물·세계관 **보강**: 추출 결과의 기존 인물과 기존 설정 보강 처리(`removeAlreadyKnownInsights`, `resolveIntegratedContent`)는 변경하지 않았습니다. 기존 테스트가 모두 통과했습니다.
- 프롬프트, 모델, 토큰 제한, 일일 사용량 한도는 변경하지 않았습니다.
- `GlobalExceptionHandler`: `AiExtractionFailedException` 전용 핸들러만 추가했습니다. 다른 예외 처리는 그대로입니다.

## 8. 테스트와 검증 결과

모든 테스트는 OpenAI를 Mock으로 대체했습니다(실제 API 호출 없음).

- `CharacterExtractionServiceTest` (20개)
  - 정상 추출, 정상 빈 결과(`[]`, 코드블록)
  - 잘못된 JSON, 잘린 JSON, 타입 오류, 객체 응답, `null`, 빈 응답, `null` 항목, 이름 누락(응답 전체 실패)
  - OpenAI 실패(내부 메시지 미포함)
  - 실패 시 해제 호출, 성공 시 해제 없음
- `WorldSettingExtractionServiceTest` (24개): 위와 같은 실패 유형 + 괄호 복구 + 분류 누락 시 ETC
- `AiExtractionExecutorTest` (11개)
  - 성공 시 확정, 실패 유형별 해제와 예외 변환, 해제 실패 시 `usageRestored=false`, 예상하지 못한 오류 시 해제
  - Rate Limit이나 이용권 부족 시 작업 미실행
  - 진행 중 중복 요청 차단, 실패 후 재실행 가능, 다른 회차는 동시 실행 가능
  - 파싱 분류 결과에 원문이 섞이지 않음
- `AiUsageReservationIntegrationTest` (H2, 7개)
  - 예약과 해제, 중복 해제 방지, 음수 방지
  - 연속 3회 실패 후 성공 시 1회만 차감
  - 자정을 넘긴 해제, 미지원 기능 해제 거부
  - **40개 동시 예약 시 한도(15)만 성공하고 모두 해제하면 정확히 0**
- `AiExtractionFailedResponseTest` (2개): 실제 응답 JSON에 code, message, `data.usageRestored`만 담기는지
- 결과: 백엔드 `./gradlew test` **217개 전부 통과**, 프론트 `npm run build`와 eslint(변경 파일) 통과
- 테스트 로그를 확인한 결과, 실패 로그에 AI 응답이나 원고 내용이 포함되지 않았습니다.

**검증하지 못한 항목**
- 실제 OpenAI가 비정상 응답을 반환하는 상황, 그리고 브라우저에서 안내 UI와 다시 실행 버튼을 눈으로 확인하는 작업은 하지 못했습니다.
  - 비용 때문에 실제 API로 실패를 재현하지 않았습니다.
  - 라이트·다크 모드와 반응형은 기존 클래스를 재사용했으므로 영향이 없을 것으로 예상하지만, 화면으로 확인하지는 않았습니다.
- 운영 리버스 프록시가 500 응답 본문을 그대로 전달하는지 확인하지 못했습니다.

## 9. 배포 시 주의사항

- **DB 스키마 변경 없음**: 새 마이그레이션은 없고, 기존 `ai_daily_usages` 컬럼에 대한 UPDATE만 추가했습니다.
- 백엔드를 먼저 배포하는 것을 권장합니다.
  - 구 프론트도 새 백엔드와 호환됩니다. 실패하면 안전한 `message`만 표시되고, 다시 실행 버튼은 없습니다.
  - 새 프론트를 구 백엔드에 붙이면 `code`가 없어서 기존 방식의 오류 문구가 표시됩니다(기능은 동작함).
- 운영 프록시가 500 응답 본문(JSON)을 그대로 전달하는지 확인해 주세요.
- 정책 변경 공지: 등장인물·세계관 추출만 "실패 시 이용권 미차감"으로 바뀌었고, 요약·충돌 감지·챗봇은 기존 정책 그대로입니다.

## 10. 추가로 개선할 수 있는 점

- 응답 유실에 따른 재차감 방지: 요청 식별 키(Idempotency-Key)와 짧은 TTL의 결과 캐시
- 다중 인스턴스 환경에서의 진행 중 요청 차단: DB나 Redis 기반 잠금
- 추출 서비스가 `@Transactional(readOnly = true)` 안에서 OpenAI를 호출하므로, 응답을 기다리는 동안 DB 커넥션 1개를 점유합니다(기존 구조, 이번 작업에서는 변경하지 않음). 트래픽이 늘면 조회 단계와 AI 호출 단계를 분리하는 것을 검토할 수 있습니다.
- 요약, 충돌 감지, 챗봇에도 같은 예약과 해제 방식을 적용할지는 정책 결정이 필요합니다.
- 서버 프로세스가 비정상 종료되면 예약이 남는 문제: 예약 기록 테이블과 만료 정리 작업이 필요합니다(현재 규모에서는 과한 구조로 판단해 제외).
