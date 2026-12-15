# 회차 조회 구조 개선 — 서버 사이드 페이지네이션 / 목록 전용 DTO / 이전 회차 분리 조회

작업일: 2026-12-15

## 1. 기존 구조의 문제점

| 화면 | 기존 방식 | 문제 |
|---|---|---|
| 회차 관리 목록 (`EpisodeListPage`) | `GET /api/novels/{novelId}/episodes`로 **전체 회차를 본문과 함께** 받은 뒤 브라우저에서 정렬하고 `slice`로 8개씩 분할 | 화면에는 8개만 보이는데, 회차 수만큼 본문 전체를 DB에서 읽고, 직렬화하고, 전송하고, 브라우저 메모리에 보관함 |
| 이전 회차 패널 (`PreviousEpisodesPanel`) | `GET /episodes/brief`로 번호와 제목만 받고, 본문은 클릭할 때 상세 API로 조회 | ① 서버가 `findAllByNovelOrderByEpisodeNumberAsc`로 **Entity 전체(본문 포함)를 SELECT**한 뒤 DTO로 변환하며 본문을 버림 ② "현재 회차보다 앞선 회차" 필터를 프론트에서 처리 ③ 회차를 빠르게 바꿔 선택하면 늦게 도착한 응답이 마지막 선택을 덮어쓸 수 있음 |

## 2. 변경된 구조 요약

```
[회차 관리 목록]
페이지 이동 → GET /episodes/paged?page=N&size=8
            → SELECT id, episode_number, title, created_at, updated_at   (본문 제외)
              FROM episodes WHERE novel_id=? ORDER BY episode_number DESC LIMIT ?,?
            + SELECT count(id) FROM episodes WHERE novel_id=?           (필요할 때만)

[이전 회차 패널]
패널 열기   → GET /episodes/brief?beforeEpisodeNumber=현재회차
            → SELECT id, episode_number, title FROM episodes
              WHERE novel_id=? AND episode_number<? ORDER BY episode_number
회차 클릭   → GET /api/episodes/{episodeId}   (기존 상세 API 재사용, 해당 회차 1건의 본문만)
```

## 3. 백엔드

### 3.1 DTO

| DTO | 용도 | 필드 |
|---|---|---|
| `EpisodeListItemResponseDto` (신규) | 회차 관리 목록 | `id`, `episodeNumber`, `title`, `createdAt`, `updatedAt` |
| `EpisodeBriefResponseDto` (기존, 생성자 public화) | 이전 회차 목록 | `id`, `episodeNumber`, `title` |
| `EpisodeResponseDto` (기존, 변경 없음) | 회차 상세, 생성, 수정 응답 | `id`, `novelId`, `title`, `episodeNumber`, `content`, `createdAt`, `updatedAt` |
| `PageResponseDto<T>` (신규, `global/common`) | 페이지 응답 공통 | `content`, `page`, `size`, `totalElements`, `totalPages`, `first`, `last` |

`PageResponseDto`를 따로 둔 이유: Spring Data의 `Page`를 그대로 직렬화하면 `pageable`, `sort` 같은 내부 필드가 노출되고, 버전에 따라 JSON 구조가 바뀔 수 있기 때문입니다. 프론트가 의존하는 필드만 고정해 두었습니다.

### 3.2 DB 조회 최적화 (`EpisodeRepository`)

- **JPQL 생성자 표현식**(`select new ...Dto(...)`)으로 DTO를 직접 만들어 **SQL 단계에서 본문 컬럼을 제외**합니다.
  - Entity를 조회한 뒤 DTO로 바꾸면서 본문을 버리는 방식은 응답 크기만 줄어들 뿐, DB 조회량은 그대로입니다.
- `where e.novel = :novel`은 `novel_id = ?` 비교로 번역되므로 `novels` 테이블과 JOIN하지 않습니다.
- `Pageable`의 page와 size는 DB의 `LIMIT/OFFSET`으로 적용됩니다. Java에서 목록을 잘라내지 않습니다.
- `countQuery`를 명시해 COUNT 쿼리에 불필요한 `ORDER BY`나 JOIN이 붙지 않게 했습니다.
  - Spring Data는 첫 페이지 결과가 size보다 적으면 COUNT 쿼리 자체를 생략합니다.
- 정렬: `order by e.episodeNumber desc`
  - `(novel_id, episode_number)`가 유니크이므로 회차 번호만으로도 순서가 항상 같게 정해집니다. 그래서 보조 정렬 키(id)는 필요 없고, 페이지 사이에 회차가 중복되거나 누락되지 않습니다.
- Entity와 테이블 구조는 변경하지 않았습니다.

### 3.3 인덱스 검토

- 엔티티의 `@UniqueConstraint(name = "uq_episodes_novel_episode_number", columnNames = {"novel_id", "episode_number"})`가 `(novel_id, episode_number)` 복합 유니크 인덱스를 만듭니다. 이 인덱스 하나로 다음을 모두 처리할 수 있습니다.
  - 작품별 조회: `novel_id = ?`
  - 회차 번호 정렬: 인덱스 순서 또는 역순 스캔이므로 filesort가 필요 없습니다.
  - 이전 회차 범위 조회: `novel_id = ? AND episode_number < ?`
  - 작품별 COUNT: 인덱스만으로 처리합니다(커버링).
- 따라서 **새 인덱스와 Flyway 마이그레이션은 추가하지 않았습니다.**
- 운영 DB에는 직접 접근하지 않았습니다. 배포 전 운영 DB에서 `SHOW INDEX FROM episodes;`로 `uq_episodes_novel_episode_number`가 있는지 확인하기를 권장합니다. 만약 없다면 새 버전의 마이그레이션 파일로 추가해야 합니다.

### 3.4 서비스와 검증 (`EpisodeService`)

- `getEpisodePage(email, novelId, page, size)`
  - `page < 0`이거나 `size`가 1~50 범위를 벗어나면 400 (`IllegalArgumentException`, DB 조회 전에 거절)
  - 사용자 조회 → 작품 조회 → 소유자 검증(기존 `validateOwner` 그대로) → 조회
- `getEpisodeBriefs(email, novelId, beforeEpisodeNumber)`
  - `beforeEpisodeNumber`가 1 미만이면 400
  - 값이 없으면 전체 회차(기존 동작과 동일)
  - 값이 있으면 그 번호보다 앞선 회차만 반환
  - 페이지 제한 없이 1화부터 직전 회차까지 모두 반환
- `GlobalExceptionHandler`에 `MethodArgumentTypeMismatchException` 핸들러를 추가했습니다.
  - `?page=abc`처럼 타입이 맞지 않는 파라미터가 기존에는 500이었지만, 이제 400을 반환합니다.

## 4. API 명세

### 4.1 회차 목록 페이지 조회 (신규)

```
GET /api/novels/{novelId}/episodes/paged?page=0&size=8
```

```json
{
  "success": true,
  "code": "OK",
  "message": "회차 목록 페이지 조회 성공",
  "data": {
    "content": [
      { "id": 120, "episodeNumber": 120, "title": "120화 제목",
        "createdAt": "2026-12-15T12:00:00", "updatedAt": "2026-12-15T13:00:00" }
    ],
    "page": 0, "size": 8, "totalElements": 120, "totalPages": 15,
    "first": true, "last": false
  }
}
```

- 범위를 벗어난 page를 요청하면 `content: []`와 함께 실제 `totalElements`, `totalPages`를 반환합니다. 프론트는 이 값을 보고 페이지를 보정합니다.
- 오류: 잘못된 page나 size → 400, 다른 사용자의 작품 → 403, 존재하지 않는 작품 → 400(기존 규칙과 동일)

### 4.2 이전 회차 목록 (기존 API 확장, 하위 호환)

```
GET /api/novels/{novelId}/episodes/brief?beforeEpisodeNumber=120
```

```json
{ "message": "회차 목록 간략 조회 성공",
  "data": [ { "id": 1, "episodeNumber": 1, "title": "1화 제목" } ] }
```

### 4.3 회차 상세 (변경 없음, 이전 회차 본문 조회에 재사용)

`GET /api/episodes/{episodeId}`

- 소유자 검증을 거친 뒤 해당 회차 1건만 본문과 함께 반환합니다.
- 회차 ID만으로 조회하지만 Episode → Novel → User 소유 관계를 검증하므로, 다른 사용자의 회차 ID로는 403이 반환됩니다.

### 4.4 회차 목록 전체 조회 (Deprecated, 유지)

`GET /api/novels/{novelId}/episodes`

- 응답 구조는 변경하지 않았습니다. 새 프론트는 이 API를 호출하지 않습니다.
- 배포 순서가 어긋나 이전 프론트 번들이 남아 있는 사용자를 위해서만 유지합니다. 사용처가 없다는 것이 확인되면 제거할 수 있습니다.

## 5. 프론트엔드 데이터 조회 흐름

### 5.1 회차 관리 목록 (`pages/EpisodeListPage.tsx`)

1. 진입하면 sessionStorage에 저장된 페이지(없으면 1)를 `page = 화면페이지 - 1`로 요청합니다.
2. 응답으로 받은 최대 8개만 그대로 렌더링합니다. 프론트에서 정렬이나 `slice`는 하지 않습니다.
3. 페이지 번호나 이전/다음 버튼을 누르면 해당 페이지를 다시 요청합니다.
   - 응답이 올 때까지 기존 목록을 흐리게(opacity) 유지해 화면이 깜빡이지 않게 합니다.
4. 요청 순서 문제 방지: effect cleanup의 `cancelled` 플래그로 이전 페이지 요청의 늦은 응답을 버립니다.
5. 중복 요청 방지: 같은 페이지를 다시 누르면 요청하지 않습니다.
6. 페이지 보정: 요청 페이지가 응답의 `totalPages`보다 크면 마지막 유효 페이지로 이동해 다시 요청합니다.
   - 예: 마지막 페이지의 마지막 회차를 삭제한 뒤 목록으로 돌아온 경우
7. 실패하면 오류 메시지와 "다시 시도" 버튼을 보여줍니다. 기존 `error-message`, `link-button` 스타일을 재사용합니다.
8. 작품(novelId)이 바뀌면 해당 작품의 저장된 페이지로 초기화하고, 이전 작품의 데이터는 표시하지 않습니다.
9. 생성, 수정, 삭제는 기존처럼 다른 화면에서 일어난 뒤 목록으로 돌아오는 구조입니다. 목록이 다시 마운트될 때마다 서버에서 최신 페이지를 받으므로 새 회차, 바뀐 제목과 번호, 전체 개수와 페이지 수가 반영됩니다.

### 5.2 이전 회차 패널 (`components/workspace/PreviousEpisodesPanel.tsx`)

1. 패널을 처음 열면 `brief?beforeEpisodeNumber=현재회차`로 목록만 조회합니다.
   - 회차 번호를 아직 입력하지 않았다면 파라미터 없이 전체를 조회합니다(기존 동작).
2. 작성 중인 회차 번호가 바뀌면 300ms 디바운스 후 다시 조회합니다. 키를 누를 때마다 요청이 나가는 것을 막기 위해서입니다.
3. 회차를 클릭하면 그때 `GET /api/episodes/{id}`로 해당 회차의 본문만 조회합니다.
4. 빠르게 다른 회차를 선택하면 이전 요청의 응답은 버립니다(`cancelled` 플래그).
5. 목록 상태와 본문 상태는 별도의 state로 관리합니다.
6. 본문은 캐시하지 않습니다. 같은 회차를 다시 선택해도 최신 본문을 새로 조회합니다.
   - 오래된 본문이 표시되거나 메모리가 계속 쌓이는 것을 막기 위해서입니다. 요청 비용은 회차 1건 수준입니다.
7. 보고 있던 회차가 새 목록에 없으면(삭제되었거나 기준 번호가 바뀐 경우) 목록 화면으로 돌아갑니다.
8. 본문 조회가 실패한 뒤 목록으로 돌아가면 목록을 다시 조회합니다.
9. 패널은 조회 전용입니다. 작성 중인 원고 state나 textarea에는 접근하지 않으므로 원고 내용과 스크롤 위치에 영향이 없습니다.
10. 마크업과 클래스명은 그대로라서 디자인, 줄바꿈, 다크 모드가 유지됩니다.

## 6. 기존 기능과의 호환성

| 기능 | 영향 | 근거 |
|---|---|---|
| 회차 상세, 작성, 수정, 삭제 | 없음 | 해당 API와 서비스 메서드는 변경하지 않음 |
| 회차 요약, 충돌 감지, 인물 추출, 세계관 추출 | 없음 | `episodeRepository.findById`만 사용하며, 목록 API나 DTO를 사용하지 않음 |
| 작품 정보 챗봇 | 없음 | `countByNovel`만 사용 |
| 작품 삭제 | 없음 | `deleteAllByNovel` 변경 없음 |
| AI 프롬프트, 조회 범위, 토큰 제한 | 없음 | 수정하지 않음 |
| 원고 일괄 가져오기 | 해당 없음 | 프로젝트에 구현되어 있지 않음 |
| 구 프론트 번들 | 정상 동작 | `GET /episodes`의 응답 구조를 유지하고, `brief`는 파라미터 없이 호출하면 기존과 동일 |

**배포 순서**: 백엔드를 먼저 배포한 뒤 프론트엔드를 배포합니다.

- 새 프론트가 먼저 나가면 `/episodes/paged`가 없어 목록 화면에 오류가 표시됩니다(재시도 버튼은 보임).
- 백엔드는 새 API만 추가하고 기존 API는 유지하므로, 먼저 배포해도 구 프론트와 호환됩니다.

## 7. 테스트 및 검증

### 7.1 자동 테스트

- `EpisodeServiceTest` (Mockito, 9개): 권한 검증(403), page와 size 검증(400), 기준 회차 번호 검증, Repository 위임, 페이지 메타데이터
- `EpisodeRepositoryTest` (`@DataJpaTest` + H2, 18개): Hibernate `StatementInspector`로 **실제 실행되는 SQL 문자열**을 캡처해 검증
  - 바인딩 값은 캡처하지 않으므로 원고 본문은 기록되지 않습니다.
  - 회차 0, 1, 8, 9, 16, 17, 120개일 때 전체 페이지 수가 각각 0, 1, 1, 2, 2, 3, 15인지
  - 최신순 정렬, 마지막 페이지에 남은 회차, 범위를 벗어난 페이지, 다른 작품의 회차가 섞이지 않는지
  - 목록 SQL: 본문 컬럼 없음, `order by ... desc`, offset/fetch 적용, JOIN 없음, 쿼리는 SELECT와 COUNT 2회(N+1 없음)
  - 첫 페이지에 전체가 들어오면 COUNT 쿼리를 생략하는지
  - 이전 회차: 비연속 번호, 1화 기준일 때 빈 목록, 99개 전체 반환(8개 제한 없음), 본문, created_at, JOIN 없이 쿼리 1회
  - 상세 조회: 해당 회차 1건만 본문과 함께 조회하는지

### 7.2 실제 캡처한 SQL (H2 방언 기준, MySQL에서는 `limit ?, ?`로 번역)

```sql
-- 변경 전: 목록과 brief 모두
select e1_0.id,e1_0.content,e1_0.created_at,e1_0.episode_number,e1_0.novel_id,e1_0.title,e1_0.updated_at
from episodes e1_0 where e1_0.novel_id=? order by e1_0.episode_number

-- 변경 후: 관리 목록
select e1_0.id,e1_0.episode_number,e1_0.title,e1_0.created_at,e1_0.updated_at
from episodes e1_0 where e1_0.novel_id=? order by e1_0.episode_number desc offset ? rows fetch first ? rows only
select count(e1_0.id) from episodes e1_0 where e1_0.novel_id=?

-- 변경 후: 이전 회차 목록
select e1_0.id,e1_0.episode_number,e1_0.title
from episodes e1_0 where e1_0.novel_id=? and e1_0.episode_number<? order by e1_0.episode_number
```

### 7.3 응답 크기 측정 (실측)

- 측정 조건: H2, 회차 120개, 회차당 본문 5,000자(한글), `ApiResponse` 래퍼를 포함해 Jackson으로 직렬화한 UTF-8 바이트 수
- 측정에 사용한 임시 테스트는 측정 후 삭제했습니다.

| 항목 | 변경 전 | 변경 후 |
|---|---|---|
| 회차 관리 목록 응답 (첫 페이지) | 1,813,433 B (120건 전체 + 본문) | 891 B (8건, 본문 없음) |
| 목록 조회 SQL이 읽는 본문 | 120건 × 5,000자 | 0 |
| 이전 회차 목록 응답 (120화 기준) | 서버는 본문까지 SELECT, 응답은 brief | 6,272 B (119건), SQL에 본문 없음 |

실제 운영 DB의 쿼리 실행 시간과 실행 계획은 측정하지 않았습니다. 응답 크기 외의 성능 개선 폭은 **예상 효과**입니다.

### 7.4 빌드

- `./gradlew test`: 전체 통과
- `npm run build`, `eslint`(변경 파일): 통과
- 브라우저 수동 확인(라이트/다크 모드, 반응형)은 이번 작업 환경에서 수행하지 않았습니다. 배포 전 확인이 필요합니다.

## 8. 추가 개선 여지

- 회차가 매우 많아지면 OFFSET이 큰 뒤쪽 페이지에서 스캔량이 늘어납니다. 필요해지면 `episode_number < ?` 기반의 커서(키셋) 페이지네이션을 검토할 수 있습니다.
- 이전 회차 목록이 수천 건이 되면 패널에 검색이나 가상 스크롤을 도입하는 것을 검토할 수 있습니다(이번 작업에서는 UI 변경 금지로 제외).
- 구 `GET /api/novels/{novelId}/episodes`는 접근 로그로 사용처가 없다는 것을 확인한 뒤 제거하면 됩니다.
