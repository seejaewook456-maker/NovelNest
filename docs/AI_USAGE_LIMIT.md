# AI 하루 사용량 제한 가이드

## 목적

OpenAI API 호출은 실제 비용이 발생하므로, 사용자별로 하루 이용 가능 횟수를 제한하고 남은 횟수를
UI에 표시한다. **기능별 제한만 적용하며, 전체 합계 제한은 두지 않는다**(최초 설계에는 전체 100회
합계 제한도 있었으나, 운영 정책상 불필요하다고 판단해 제거했다 — 아래 "변경 이력" 참고).

---

## 1. 일일 이용권 정책 (2026-12-28 개편)

| 기능 | 기본 이용권(`BASIC`) | 신규 가입자 혜택(`WELCOME`) |
|---|---|---|
| 회차 요약(`EPISODE_SUMMARY`) | 3회 | 10회 |
| 설정 충돌 감지(`CONFLICT_DETECTION`) | 3회 | 10회 |
| 등장인물 추출(`CHARACTER_EXTRACTION`) | 3회 | 10회 |
| 세계관 설정 추출(`WORLDVIEW_EXTRACTION`) | 3회 | 10회 |
| 작품 정보 챗봇(`AI_CHAT`) | 5회 | 20회 |

- 혜택은 기본 이용권에 **더해지지 않고 대체**한다(혜택 기간의 회차 요약은 13회가 아니라 10회).
- 사용자 계정 단위이며 기능별로 완전히 독립적이다. 남은 이용권은 다음 날로 이월되지 않는다.
- `remaining = max(0, limit - used)`. 정책이 바뀐 날에도 그날의 사용 기록은 유지하고 새 한도만 적용한다.
- **성공한 요청만 정확히 1회 차감**한다. OpenAI 오류·타임아웃·빈 응답·파싱 실패·결과 저장 실패·내부 오류는
  5개 기능 모두 차감하지 않는다. "충돌 없음", "추출 결과 없음" 같은 정상적인 빈 결과는 성공이므로 차감한다.

### 신규 가입자 혜택 기간

- 가입 당일을 1일 차로 포함한 **KST 달력 날짜 30일**. 시작 = 가입 완료 시각, 종료 = (가입일 + 30일) 00:00.
- 종료 시각은 포함하지 않는다: `시작 <= 현재 < 종료`일 때만 적용.
- 720시간이 아니라 날짜 기준인 이유: 종료가 항상 00:00이라 일일 충전 시점과 일치하고, 하루 중간에 한도가 바뀌지 않는다.

| 가입 시각(KST) | 혜택 종료(미포함) |
|---|---|
| 2026-12-28 16:00 | 2027-01-27 00:00 |
| 2027-01-01 | 2027-01-31 00:00 |
| 2027-01-10 23:00 | 2027-02-09 00:00 |
| 2027-02-01 | 2027-03-03 00:00 |

- **신규 회원**: 이메일/Google/Kakao 모두 새 계정이 실제로 만들어질 때 한 번만 설정된다(`WelcomeBenefitPolicy.grant`).
  재로그인·토큰 재발급·비밀번호 변경·새 작품 생성 등으로 재지급·연장되지 않는다.
- **기존 회원**(2026-12-28 00:00 KST 이전 가입): 2026-12-28 00:00 ~ 2027-01-27 00:00으로 고정.
  배포가 늦어져도 종료일은 바뀌지 않으므로, 실제로 누리는 기간은 배포가 늦어진 만큼 짧아진다.
- 탈퇴 후 14일이 지나 재가입하면 새 계정이므로 혜택이 다시 부여된다(기존 재가입 정책을 그대로 따른 결과).

---

## 2. Asia/Seoul 기준 매일 00:00 초기화 규칙

서버/DB/Docker 컨테이너의 기본 시간대가 UTC여도, 초기화 기준은 항상 **Asia/Seoul의 날짜 경계**를
따른다.

- 별도 스케줄러가 매일 자정에 전체 사용자 행을 일괄 `UPDATE`하는 방식은 사용하지 않는다.
- 대신 사용량 데이터에 **사용 기준일(`usage_date`)**을 저장하고, `(user_id, usage_date)`에 유니크
  제약을 건다. 사용자가 AI 기능을 호출하거나 사용량을 조회할 때마다 `LocalDate.now(clock)`(Asia/Seoul
  기준)으로 오늘 날짜의 행을 찾고, 없으면 그 순간 0으로 새로 만든다.
- 즉 "초기화"는 기존 행을 0으로 되돌리는 것이 아니라, 날짜가 바뀌면 **자연스럽게 새 행이 생성**되는
  방식으로 구현되어 있다. 지난 날짜의 행은 삭제되지 않고 이력으로 남는다.
- 시간대는 `Clock` 빈(`org.example.global.config.ClockConfig`, `Clock.system(ZoneId.of("Asia/Seoul"))`)을
  통해서만 얻는다. 서비스 코드에서 `LocalDate.now()`를 직접 호출하지 않으므로, 테스트에서
  `Clock.fixed(...)`로 교체해 날짜 경계 동작을 실제 시각에 의존하지 않고 검증할 수 있다.

---

## 3. 백엔드 구조

| 파일 | 역할 |
|---|---|
| `aiusage/enums/AiFeatureType` | 5개 기능 + 한글 라벨(소진 메시지에 사용) |
| `aiusage/enums/AiUsagePolicyType` | 정책 종류(`BASIC`, `WELCOME`) |
| `aiusage/config/AiUsageLimitProperties` | 정책별·기능별 개수(`app.ai.usage.policy.*`) |
| `aiusage/policy/AiUsagePolicyResolver` | **"지금 어떤 정책인가"와 "그 정책의 한도"를 판단하는 유일한 곳** |
| `user/policy/WelcomeBenefitPolicy` | 혜택 기간 계산·활성 여부·남은 일수 |
| `aiusage/service/AiUsageService` | 이용권 예약(`reserve`)·복구(`release`)·조회(`getDailyUsage`) |
| `aiusage/service/AiDailyUsageRowInitializer` | 오늘 행이 없을 때 생성(분리 이유는 7절) |
| `global/ai/service/AiExtractionExecutor` | 분당 제한 → 예약 → AI 실행 → 확정/복구. 5개 기능 공통 |

**설계 이유**: 조회 API와 실제 실행 제한이 각자 한도를 계산하면 "화면은 10회인데 3회에서 막히는" 불일치가 생긴다.
그래서 두 경로 모두 `AiUsagePolicyResolver`만 사용한다. 요청 시점마다 종료 시각과 비교하므로 혜택 종료를
처리하는 배치도 필요 없다. 과거 혜택 기간은 DB에 그대로 남는다.

### 실행 흐름

```
1. 사용자/권한/리소스 검증 — 실패 시 이용권 영향 없음
2. 분당 Rate Limit (AI_RATE_LIMIT.md)
3. reserve(): 같은 시각으로 날짜·정책을 한 번에 결정 → 조건부 UPDATE로 1회 예약(부족하면 429)
4. OpenAI 호출 → 파싱·검증 → (요약/충돌 감지) 결과 저장
5. 성공: 예약이 사용량으로 확정 / 실패: release()로 예약 당시 날짜의 1회를 복구
```

- 등장인물·세계관 추출은 `execute()`(같은 회차 중복 실행 거절 포함), 요약·충돌 감지·챗봇은 `run()`을 쓴다.
- 요약·충돌 감지·챗봇은 메서드 전체 트랜잭션을 "조회 / AI 호출 / 저장"으로 나눴다. AI 응답을 기다리는 동안
  DB 커넥션을 잡지 않고, 저장 커밋 실패도 실패로 감지해 이용권을 되돌릴 수 있다.
- 실패 응답 형식은 [AI_EXTRACTION_FAILURE.md](AI_EXTRACTION_FAILURE.md) 참고.
- 서버 프로세스가 처리 중 강제 종료되면 복구 코드가 실행되지 못해 1회가 차감된 채 남는다(알려진 한계).

---

## 4. 환경변수

| 기능 | 기본 이용권 | 혜택 이용권 |
|---|---|---|
| 회차 요약 | `AI_BASIC_DAILY_SUMMARY_LIMIT` (3) | `AI_WELCOME_DAILY_SUMMARY_LIMIT` (10) |
| 설정 충돌 감지 | `AI_BASIC_DAILY_CONFLICT_LIMIT` (3) | `AI_WELCOME_DAILY_CONFLICT_LIMIT` (10) |
| 등장인물 추출 | `AI_BASIC_DAILY_CHARACTER_LIMIT` (3) | `AI_WELCOME_DAILY_CHARACTER_LIMIT` (10) |
| 세계관 설정 추출 | `AI_BASIC_DAILY_WORLDVIEW_LIMIT` (3) | `AI_WELCOME_DAILY_WORLDVIEW_LIMIT` (10) |
| 작품 정보 챗봇 | `AI_BASIC_DAILY_CHAT_LIMIT` (5) | `AI_WELCOME_DAILY_CHAT_LIMIT` (20) |

값이 없으면 괄호 안의 기본값을 쓴다. **예전 `AI_DAILY_*_LIMIT`는 더 이상 읽지 않는다.** 운영 `.env`에 예전 값
(예: 20)이 남아 있어도 새 정책을 덮어쓰지 못하게 하려고 이름을 바꿨다. 남아 있는 값은 지워도 되고 두어도 무해하다.

---

## 5. 사용량 조회 API

```
GET /api/ai/usage/daily
Authorization: Bearer {accessToken}
```

이 조회 자체는 사용 횟수에 포함되지 않는다(읽기 전용, `@Transactional(readOnly = true)`).

**Response (200) — 혜택 적용 중**
```json
{
  "success": true,
  "code": "OK",
  "message": "AI 사용량 조회 성공",
  "data": {
    "usageDate": "2026-12-28",
    "timezone": "Asia/Seoul",
    "nextResetAt": "2026-12-29T00:00:00+09:00",
    "policy": "WELCOME",
    "welcomeBenefit": {
      "active": true,
      "startedAt": "2026-12-28T00:00:00+09:00",
      "expiresAt": "2027-01-27T00:00:00+09:00",
      "remainingDays": 30
    },
    "summary":   { "used": 1, "remaining": 9,  "limit": 10, "basicLimit": 3 },
    "conflict":  { "used": 0, "remaining": 10, "limit": 10, "basicLimit": 3 },
    "character": { "used": 0, "remaining": 10, "limit": 10, "basicLimit": 3 },
    "worldview": { "used": 0, "remaining": 10, "limit": 10, "basicLimit": 3 },
    "chat":      { "used": 2, "remaining": 18, "limit": 20, "basicLimit": 5 }
  }
}
```

**혜택 종료 후** — 달라지는 부분만 표시(과거 기간은 그대로 내려온다)
```json
{
  "policy": "BASIC",
  "welcomeBenefit": {
    "active": false,
    "startedAt": "2026-12-28T00:00:00+09:00",
    "expiresAt": "2027-01-27T00:00:00+09:00",
    "remainingDays": 0
  },
  "summary": { "used": 0, "remaining": 3, "limit": 3, "basicLimit": 3 },
  "chat":    { "used": 0, "remaining": 5, "limit": 5, "basicLimit": 5 }
}
```

- `remainingDays`: 오늘 포함. 시작일 30, 다음 날 29, 마지막 날 1, 종료 후 0.
- `policy`, `welcomeBenefit`, `basicLimit`은 추가된 필드이고 기존 필드는 이름과 의미가 그대로다.
- 혜택 정보가 없는 계정은 `startedAt`/`expiresAt`이 `null`, `active`가 `false`다.

프론트엔드 연동 상세(공통 훅/컴포넌트, 표시 위치)는 `FRONTEND_API.md`의
"AI 사용량(AiUsage) API" 섹션을 참고.

---

## 6. 제한 초과 응답 예시

기존 `ErrorCode`/`BusinessException`/`GlobalExceptionHandler` 구조를 그대로 활용한다. 이미
`EMAIL_CODE_RESEND_TOO_SOON`이 같은 용도로 `429 Too Many Requests`를 쓰고 있어 동일한 관례를
따랐다.

**기능 제한 초과** — `AI_DAILY_FEATURE_LIMIT_EXCEEDED` (429)
```json
{
  "success": false,
  "code": "AI_DAILY_FEATURE_LIMIT_EXCEEDED",
  "message": "오늘의 회차 요약 이용권을 모두 사용했습니다. AI 도구 이용권은 매일 00:00에 충전됩니다."
}
```
메시지의 기능명(`회차 요약` 등)은 `AiFeatureType.getLabel()`에서 가져오므로 기능마다 하드코딩하지 않는다.

프론트엔드는 이 `message`를 그대로 사용자에게 보여준다.

---

## 7. 동시성 제어

**선택한 방식: 조건부 UPDATE (원자적 증가)**

```sql
UPDATE ai_daily_usages
SET summary_count = summary_count + 1
WHERE user_id = :userId AND usage_date = :usageDate AND summary_count < :featureLimit
```

- 값을 먼저 조회한 뒤 애플리케이션 메모리에서 더하고 다시 저장하는 방식(동시 요청에 취약)은
  사용하지 않는다. 위 UPDATE 문 하나로 "제한 이내인지 확인 + 증가"를 원자적으로 처리한다.
- 갱신된 행 수가 1이면 성공, 0이면 실패(제한 초과 또는 아직 행이 없음)로 판단한다. MySQL InnoDB의
  행 잠금 덕분에 같은 사용자의 동시 요청은 이 UPDATE 문에서 자연스럽게 직렬화되어, 여러 서버
  인스턴스로 확장되어도(로컬 메모리가 아니라 DB가 기준이므로) 제한을 초과할 수 없다.
- **왜 비관적 락(`SELECT ... FOR UPDATE`)이나 낙관적 락(`@Version`)이 아닌 조건부 UPDATE를
  선택했는가**: "조회 후 조건에 따라 갱신"을 별도 락 없이 한 왕복(round-trip)의 UPDATE 문으로 끝낼 수
  있어 가장 단순하고, 재시도 로직(낙관적 락의 경우 필요)도 필요 없다. 조회를 먼저 하고 잠그는 비관적
  락 방식보다 락 보유 시간이 짧다.
- `reserve()`와 `release()`는 각각 `REQUIRES_NEW`로 즉시 커밋되는 짧은 트랜잭션이다. 호출부가 `readOnly`
  트랜잭션이어도 동작하고, OpenAI 응답을 기다리는 동안 사용량 행을 잠그지 않는다.
- `release()`는 예약 당시의 날짜와 `count > 0` 조건으로 감소시키고, 같은 예약은 한 번만 해제한다. 그래서 자정을
  넘겨 실패해도 다른 날짜의 사용량이 줄지 않고, 음수나 중복 복구가 생기지 않는다.
- **행 생성과 증가를 별도 빈으로 분리한 이유**: 오늘 첫 호출 시 행이 없으면 새로 만드는데,
  동시에 여러 요청이 처음 진입하면 `(user_id, usage_date)` 유니크 제약으로 하나만 성공하고 나머지는
  `DataIntegrityViolationException`을 받는다. Hibernate는 flush 중 이런 예외가 나면 **자바 코드에서
  잡아도** 그 트랜잭션을 내부적으로 rollback-only로 표시해버려, 같은 트랜잭션에서 계속 진행하면
  커밋 시점에 `UnexpectedRollbackException`이 난다. 그래서 행 생성은 `AiDailyUsageRowInitializer`라는
  별도 빈의 `REQUIRES_NEW` 트랜잭션으로 분리했다 — 실패해도 그 트랜잭션만 깨끗하게 롤백·종료되고,
  `AiUsageService.reserve()`가 이어서 쓰는 트랜잭션(세션)은 전혀 영향을 받지 않는다. 이
  문제는 실제로 동시성 통합 테스트(`AiUsageServiceIntegrationTest`)를 작성하는 과정에서 발견되어
  수정했다.

---

## 8. Flyway 마이그레이션

- `V6__add_ai_daily_usage.sql` — `ai_daily_usages` 테이블 신규 생성(전체 합계 컬럼 `total_count`
  포함한 최초 버전).
- `V7__remove_ai_daily_usage_total_count.sql` — 전체 합계 제한 정책을 폐지하면서 `total_count`
  컬럼을 제거. 두 마이그레이션 모두 V1~V5와 동일하게 `information_schema`로 존재 여부를 먼저
  확인한 뒤 필요할 때만 DDL을 동적으로 실행한다(운영 DB에 이미 반영되어 있어도 안전, 재실행해도
  안전).

```sql
-- V7__remove_ai_daily_usage_total_count.sql
ALTER TABLE ai_daily_usages DROP COLUMN total_count;
```

- `V11__add_welcome_benefit_to_users.sql`, `V12__BackfillWelcomeBenefit`(Java) — 신규 가입자 혜택 기간 컬럼 추가와
  기존 회원 값 채우기. 자세한 내용은 [DB_MIGRATION.md](DB_MIGRATION.md) 참고.
- 운영은 `spring.jpa.hibernate.ddl-auto=validate`를 그대로 유지한다. 스키마 변경은 이 마이그레이션
  파일들로만 이루어지며, 엔티티 자동 반영에 의존하지 않는다.
- 로컬 개발 환경(`mydb`, MySQL 9.6)에 V6·V7을 실제로 순서대로 적용해 확인했다 — Flyway가 schema
  `mydb`를 version 5 → 6 → 7로 마이그레이션했고, `DESCRIBE`/`SHOW CREATE TABLE`로 `total_count`
  컬럼이 제거되고 나머지 컬럼·유니크 제약·FK는 그대로인 것을 직접 확인했다.

---

## 9. 테스트

### 백엔드 (2026-12-28 기준 전체 249개 통과)

- `WelcomeBenefitPolicyTest` — 연말·월말·윤년·자정 직전/직후 가입, 남은 일수, 종료 경계(Clock 시간대는 UTC)
- `AiUsageServiceIntegrationTest`(H2) — 정책별 한도와 기능 독립성, 2026-12-28 00:00:00 / 2027-01-26 23:59:59 /
  2027-01-27 00:00:00 경계에서 조회와 실행의 정책 일치, 자정을 넘긴 실패 복구, 동시 요청
- `AiUsageReservationIntegrationTest`(H2) — 5개 기능 실패 복구, 중복 복구 방지, 동시 예약·해제
- `V12BackfillWelcomeBenefitTest`(H2) — 기존/이후 가입자, UTC로 저장된 가입 일시, 덮어쓰기 방지
- `EpisodeSummaryServiceTest`, `ConflictDetectionServiceTest`, `ChatServiceTest` — 호출·파싱·저장 실패 시 복구
- `UserServiceTest`, `CustomOAuth2UserServiceTest` — 가입 경로 3종 지급, 기존 회원 로그인 시 불변
- `AiDailyUsageResponseJsonTest` — 응답 JSON 필드 이름 고정

OpenAI는 모두 가짜 객체로 대체하므로 테스트 비용이 발생하지 않는다. 시간은 `Clock.fixed(...)`로 고정한다.
H2에서는 Flyway를 끄고 엔티티 기준으로 스키마를 만든다(`V1~V11`은 MySQL 전용 동적 SQL).

### 실행 방법

```bash
./gradlew test
./gradlew test --tests "org.example.domain.aiusage.*"
```

### 프론트엔드

이 프로젝트는 별도 프론트엔드 테스트 러너(Jest/Vitest 등)가 구성되어 있지 않다(`package.json`에
`test` 스크립트 없음). 대신 아래로 검증했다.

- `npx tsc -b` — 타입 검사
- `npx eslint .` — 린트(수정한 파일 기준 새 에러 없음)
- `npx vite build --mode production` — 프로덕션 빌드

---

## 10. 프론트 표시

| 화면 | 위치 |
|---|---|
| 회차 상세 페이지 | AI 도구 4개 카드에 "오늘 남은 횟수 N / M회", 박스 하단에 충전 안내. 혜택 적용 중이면 바로 아래에 `WelcomeBenefitNotice` |
| 작품 상세 / 회차 작성 / 회차 수정 | 공통 `AiChatPanel`에 챗봇 남은 횟수와 충전 안내 |

- 혜택 안내문은 `welcomeBenefit.active`가 `true`일 때만 렌더링하며, 아니면 요소 자체가 없어 여백도 남지 않는다.
- 남은 횟수가 0이면 버튼을 잠그고 "오늘의 회차 요약 이용권을 모두 사용했습니다. AI 도구 이용권은 매일 00:00에
  충전됩니다."처럼 기능 이름이 들어간 문구를 보여준다.
- 횟수·일수는 모두 서버 값이다. 조회에 실패하면 가짜 기본값 대신 오류 안내를 보여주고 버튼을 잠근다.
- 재조회 시점: 화면 진입·이동(30초 이상 지난 값), AI 성공/실패 직후, 탭 복귀, `nextResetAt` 도달 시 1회.

---

## 11. 운영 배포

**주의**: `main`에 병합하면 GitHub Actions(백엔드)와 Vercel(프론트)이 동시에 배포를 시작한다. 새 프론트는
구 백엔드에서도 동작하고(혜택 안내문만 숨김) 구 프론트도 새 백엔드에서 동작하므로 순서가 어긋나도 화면은 깨지지 않는다.
순서를 확실히 지키려면 Vercel에서 자동 배포를 잠시 멈추고 백엔드 확인 후 배포한다.

1. 운영 DB 백업
2. 운영 `.env`에 새 이름의 환경변수가 의도치 않게 들어 있지 않은지 확인
3. 백엔드 배포 → 로그에서 `version "11 ..."`, `version "12 ..."`, `Welcome benefit backfilled. existingUsers=…, newUsers=…, createdAtZone=…` 확인
4. `createdAtZone`이 기존 서버의 시간대와 같은지 확인(배포와 동시에 컨테이너 TZ를 바꾸지 말 것)
5. 조회 API에서 기존 계정의 `expiresAt`이 `2027-01-27T00:00:00+09:00`인지, 한도가 10/10/10/10/20인지 확인
6. 프론트 배포 → 안내문·남은 횟수 표시 확인 → 로그인·회차·AI 기능 회귀 확인

컬럼은 NULL을 허용하므로 이전 백엔드 이미지로 되돌려도 가입과 조회가 동작한다(되돌린 동안 가입한 회원은 혜택 정보가 비어 기본 이용권이 적용된다).

---

## 12. 향후 유료 정책 확장 (미구현 — 계획만)

결제, 구독, 추가 이용권 구매, 프로모션, 혜택 연장은 **구현되어 있지 않다.** 추가할 때의 방향:

1. `AiUsagePolicyType`에 새 정책을, `AiUsageLimitProperties`에 해당 한도를 추가한다.
2. `AiUsagePolicyResolver.resolve()`에 우선순위(예: 유료 > 혜택 > 기본)를 정한다. 조회와 실행에 동시에 반영된다.
3. 혜택 연장은 새 메서드로 `welcome_benefit_expires_at`만 바꾸면 된다(현재는 의도적으로 재설정을 막아 두었다).
4. 구매한 이용권처럼 날짜가 바뀌어도 남는 이용권은 일일 카운터로 표현할 수 없으므로 별도 잔액 테이블이 필요하다.

### 운영 지표

- 구현됨: GA4 이벤트(`FRONTEND_API.md`), 서버 로그의 기능·정책·성공/실패, OpenAI 응답의 입력/출력 토큰 수
- 미구현: 사용자별 비용, 혜택 종료 후 잔존율, 정책별 소진율 대시보드. `ai_daily_usages`와 로그 집계가 추가로 필요하다.

---

## 변경 이력

- **최초 설계**: 기능별 제한 + 전체 합계 100회 제한을 함께 적용(`total_count` 컬럼,
  `AI_DAILY_TOTAL_LIMIT` 환경변수, `AI_DAILY_TOTAL_LIMIT_EXCEEDED` 예외).
- **정책 변경**: 전체 합계 제한이 불필요하다고 판단되어 제거. 기능별 제한만 남기고,
  `total_count` 컬럼은 `V7__remove_ai_daily_usage_total_count.sql`로 삭제했다.
- **정책 변경**: AI 챗봇 하루 제한을 50회에서 20회로 하향 조정
  (`AiUsageLimitProperties.chat` 기본값, `AI_DAILY_CHAT_LIMIT` 기본값). 스키마/코드 구조 변경은
  없고 제한값(설정)만 바뀐 것이라 별도 Flyway 마이그레이션은 필요하지 않다.
- **기능 추가**: 이 하루 사용량 제한과는 별도로, 짧은 시간에 몰아서 요청하는 남용을 막기 위한
  **분당 Rate Limit**(사용자당 최근 60초 10회, 5개 기능 전체 합계 기준)을 추가했다. 이 하루 사용량
  검사보다 먼저 실행되며, 자세한 내용은 [AI_RATE_LIMIT.md](./AI_RATE_LIMIT.md) 참고.
- **정책 개편(2026-12-28)**: 20/15/15/15/20회 단일 정책을 기본(3/3/3/3/5)과 신규 가입자 혜택(10/10/10/10/20)으로 나눴다.
  요약·충돌 감지·챗봇도 실패 시 차감하지 않도록 바꾸고 `checkAndIncrement`를 `reserve`/`release`로 통합했다.
  환경변수 이름을 `AI_BASIC_DAILY_*` / `AI_WELCOME_DAILY_*`로 변경했다.

이 문서는 위 변경들을 모두 반영한 최종 정책을 기준으로 작성되어 있다.
