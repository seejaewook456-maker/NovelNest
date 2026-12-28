package org.example.domain.conflictdetection.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.domain.aiusage.enums.AiFeatureType;
import org.example.domain.conflictdetection.dto.ConflictDetectionResponseDto;
import org.example.domain.conflictdetection.dto.ConflictResultDto;
import org.example.domain.conflictdetection.entity.ConflictDetectionResult;
import org.example.domain.conflictdetection.repository.ConflictDetectionResultRepository;
import org.example.domain.episode.entity.Episode;
import org.example.domain.episode.repository.EpisodeRepository;
import org.example.domain.novel.entity.Novel;
import org.example.domain.user.entity.User;
import org.example.domain.user.repository.UserRepository;
import org.example.global.ai.context.CharacterContext;
import org.example.global.ai.context.EpisodeSummaryContext;
import org.example.global.ai.context.NovelAiContext;
import org.example.global.ai.context.NovelAiContextService;
import org.example.global.ai.context.WorldSettingContext;
import org.example.global.ai.exception.AiExtractionFailure;
import org.example.global.ai.service.AiExtractionExecutor;
import org.example.global.ai.service.OpenAiService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ConflictDetectionService {

    // 작가의 창작을 존중하면서 충돌 가능성만 제안하도록 역할 지시
    private static final String DETECTION_INSTRUCTIONS =
            "당신은 소설 설정 충돌 탐지 전문가입니다. 주어진 새 회차 본문과 기존 설정(등장인물, 세계관, 직전 회차 요약)을 비교하여 충돌 가능성을 분석합니다.\n\n" +
            "[판단 원칙]\n" +
            "1. 제공된 기존 설정과 새 회차 본문을 비교합니다. 등록된 등장인물·세계관 설정을 가장 중요한 기준으로 삼으세요.\n" +
            "2. 직전 회차 요약은 최근 사건과 상태 변화를 확인하는 보조 자료로만 사용하세요.\n" +
            "3. 참고 데이터에 없는 내용을 임의로 만들어내 충돌이라고 판단하지 마세요.\n" +
            "4. 정보가 부족해 판단할 수 없는 부분은 충돌로 단정하지 말고, 충돌이 확실한 경우에만 결과에 포함하세요.\n" +
            "5. 설정의 자연스러운 변화(시간 경과에 따른 성장, 사건에 따른 관계 변화 등)와 실제 모순을 구분하세요.\n" +
            "6. 새 회차 본문 자체 안에서 발생하는 내부 모순도 함께 감지하세요.\n" +
            "7. 충돌 근거가 되는 기존 설정 또는 회차를 existingInfo에 명확히 표시하세요.\n\n" +
            "[실제 충돌로 볼 수 있는 사례]\n" +
            "사망한 인물이 설명 없이 다시 등장 / 파괴된 물건이 복구 설명 없이 재등장 / 기존 성별·나이·외형이 설명 없이 변경 / " +
            "능력 제한과 맞지 않는 행동 / 세계관 규칙과 어긋나는 사건 / 인물 관계가 설명 없이 반대로 변경 / " +
            "직전 회차의 장소·부상·소지품 상태와 불일치\n\n" +
            "[충돌로 판단하지 말아야 할 사례]\n" +
            "시간 경과에 따른 나이 증가 / 사건을 통한 소속·관계 변경 / 치료나 각성으로 인한 상태 변화 / " +
            "새롭게 공개된 설정 / 의도적인 거짓말 또는 인물의 오해\n\n" +
            "[출력 형식 규칙]\n" +
            "1. 순수 JSON 배열만 반환하세요. 설명, 마크다운 코드블록 등 다른 텍스트는 절대 포함하지 마세요.\n" +
            "2. 충돌이 없으면 빈 배열 []만 반환하세요.\n" +
            "3. 작가의 창작을 검열하거나 수정하지 마세요. 충돌 가능성만 지적하세요.\n" +
            "4. 의도적인 반전이나 복선일 가능성을 항상 고려하세요. 확실하지 않으면 severity를 LOW로 설정하세요.\n" +
            "5. '검토 필요', '충돌 가능성이 있습니다' 같은 표현을 사용하고 단정하지 마세요.\n" +
            "6. type은 CHARACTER_CONFLICT / PERSONALITY_CONFLICT / RELATIONSHIP_CONFLICT / WORLD_SETTING_CONFLICT / ABILITY_CONFLICT / TIMELINE_CONFLICT 중 하나로 설정하세요.\n" +
            "7. severity 기준: HIGH(사망/생존 충돌, 나이 등 명확한 정보 충돌, 세계관 규칙 위반), MEDIUM(성격 급변, 관계 설정 애매, 능력 조건 불명확), LOW(추가 설명 권장, 독자 혼동 우려).\n" +
            "8. 동일한 충돌을 중복 보고하지 마세요.\n" +
            "9. 모든 문자열 값은 유효한 JSON 문자열이어야 합니다. 값 안에 큰따옴표(\")가 필요하면 반드시 \\\"로 이스케이프하거나 " +
            "작은따옴표(')로 바꿔 쓰세요. 줄바꿈이 필요하면 \\n으로 이스케이프하세요. 대사를 인용할 때 특히 주의하세요.\n" +
            "10. 응답 길이 제한을 넘겨 JSON이 잘리지 않도록, 충돌은 최대 10개까지만 severity가 높은 순으로 보고하고, " +
            "각 필드(특히 description, suggestion)는 1~2문장으로 간결하게 작성하세요.";

    private final EpisodeRepository episodeRepository;
    private final ConflictDetectionResultRepository conflictDetectionResultRepository;
    private final UserRepository userRepository;
    private final NovelAiContextService novelAiContextService;
    private final OpenAiService openAiService;
    private final ObjectMapper objectMapper;
    private final AiExtractionExecutor aiExecutor;
    private final TransactionTemplate transactionTemplate;

    @Value("${app.ai.conflict.max-output-tokens}")
    private int conflictMaxOutputTokens;

    // AI 충돌 탐지 실행 후 결과를 DB에 upsert
    // 메서드 전체를 하나의 트랜잭션으로 묶지 않고 "조회 → AI 호출 → 저장"으로 나눈다.
    // AI 응답을 기다리는 동안 DB 커넥션을 붙잡지 않고, 저장 커밋 실패까지 실행기가 감지해 이용권을 되돌릴 수 있다.
    public ConflictDetectionResponseDto detectConflicts(String email, Long episodeId) {
        DetectionTarget target = transactionTemplate.execute(status -> {
            User user = findUserByEmail(email);
            Episode episode = findEpisodeById(episodeId);
            Novel novel = episode.getNovel();
            validateOwner(novel, user);

            NovelAiContext context = novelAiContextService.buildForConflictDetection(novel, episode);
            return new DetectionTarget(user.getId(), novel.getId(), episode, buildInput(episode, novel, context));
        });

        log.info("Conflict detection started. episodeId={}, userId={}", episodeId, target.userId());

        // 분당 Rate Limit → 이용권 1회 예약 → AI 호출·파싱·저장. 실패하면 예약한 이용권을 되돌린다.
        // 충돌이 하나도 없는 결과([])는 정상 성공이므로 기존과 같이 1회 차감된다.
        return aiExecutor.run(AiFeatureType.CONFLICT_DETECTION, target.userId(), target.novelId(), episodeId, () -> {
            String aiResponse = AiExtractionExecutor.callAi(
                    () -> openAiService.generateText(DETECTION_INSTRUCTIONS, target.input(), conflictMaxOutputTokens));
            List<ConflictResultDto> conflicts = parseAiResponse(aiResponse);

            // 결과를 JSON으로 직렬화해 DB에 upsert — 재분석 시 기존 결과를 덮어씀
            String conflictsJson = serializeConflicts(conflicts);
            ConflictDetectionResult saved = transactionTemplate.execute(
                    status -> saveResult(target.episode(), conflictsJson, conflicts.size()));

            log.info("Conflict detection complete. episodeId={}, conflictCount={}, userId={}",
                    episodeId, conflicts.size(), target.userId());
            String episodeTitle = target.episode().getEpisodeNumber() + "화 - " + target.episode().getTitle();
            return new ConflictDetectionResponseDto(episodeTitle, conflicts, saved.getUpdatedAt());
        });
    }

    private record DetectionTarget(Long userId, Long novelId, Episode episode, String input) {
    }

    private ConflictDetectionResult saveResult(Episode episode, String conflictsJson, int conflictCount) {
        return conflictDetectionResultRepository.findByEpisode(episode)
                .map(existing -> {
                    existing.update(conflictsJson, conflictCount);
                    return existing;
                })
                .orElseGet(() -> conflictDetectionResultRepository.save(
                        ConflictDetectionResult.builder()
                                .episode(episode)
                                .conflictsJson(conflictsJson)
                                .conflictCount(conflictCount)
                                .build()
                ));
    }

    // DB에서 저장된 충돌 탐지 결과 조회 — 없으면 null 반환
    @Transactional(readOnly = true)
    public ConflictDetectionResponseDto getConflictResult(String email, Long episodeId) {
        User user = findUserByEmail(email);
        Episode episode = findEpisodeById(episodeId);
        validateOwner(episode.getNovel(), user);

        return conflictDetectionResultRepository.findByEpisode(episode)
                .map(result -> {
                    List<ConflictResultDto> conflicts = parseJson(result.getConflictsJson());
                    String episodeTitle = episode.getEpisodeNumber() + "화 - " + episode.getTitle();
                    return new ConflictDetectionResponseDto(episodeTitle, conflicts, result.getUpdatedAt());
                })
                .orElse(null);
    }

    // AI에게 전달하는 입력 텍스트 조립 — [기존 등장인물 설정] → [기존 세계관 설정] → [직전 회차 요약] → [검사할 새 회차 본문] 순
    private String buildInput(Episode episode, Novel novel, NovelAiContext context) {
        StringBuilder sb = new StringBuilder();

        // 작품 정보
        sb.append("[작품 정보]\n");
        sb.append("제목: ").append(novel.getTitle()).append("\n");
        sb.append("장르: ").append(novel.getGenre() != null ? novel.getGenre() : "없음").append("\n");
        sb.append("설명: ").append(novel.getDescription() != null ? novel.getDescription() : "없음").append("\n\n");

        // 기존 등장인물 설정
        sb.append("[기존 등장인물 설정]\n");
        List<CharacterContext> characters = context.characters();
        if (characters.isEmpty()) {
            sb.append("등록된 등장인물 정보 없음\n");
        } else {
            sb.append(toJson(characters.stream().map(c -> {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("name", c.name());
                map.put("role", c.role() != null ? c.role() : "");
                map.put("age", c.age() != null ? c.age() : "");
                map.put("personality", c.personality() != null ? c.personality() : "");
                map.put("speechStyle", c.speechStyle() != null ? c.speechStyle() : "");
                map.put("description", c.description() != null ? c.description() : "");
                return map;
            }).collect(Collectors.toList()))).append("\n");
        }
        sb.append("\n");

        // 기존 세계관 설정
        sb.append("[기존 세계관 설정]\n");
        List<WorldSettingContext> worldSettings = context.worldSettings();
        if (worldSettings.isEmpty()) {
            sb.append("등록된 세계관 정보 없음\n");
        } else {
            sb.append(toJson(worldSettings.stream().map(w -> {
                Map<String, Object> map = new LinkedHashMap<>();
                map.put("category", w.category());
                map.put("title", w.title());
                map.put("content", w.content() != null ? w.content() : "");
                return map;
            }).collect(Collectors.toList()))).append("\n");
        }
        sb.append("\n");

        // 직전 회차 요약 (회차 번호 오름차순 — 시간 순으로 맥락 파악)
        sb.append("[직전 회차 요약]\n");
        List<EpisodeSummaryContext> summaries = context.episodeSummaries();
        if (summaries.isEmpty()) {
            sb.append("이전 회차 요약이 없습니다.\n");
        } else {
            for (EpisodeSummaryContext es : summaries) {
                sb.append(es.episodeNumber()).append("화 - ")
                  .append(es.episodeTitle()).append(": ")
                  .append(es.summary()).append("\n");
            }
        }
        sb.append("\n");

        // 검사할 새 회차 본문
        sb.append("[검사할 새 회차 본문]\n");
        sb.append("회차 번호: ").append(episode.getEpisodeNumber()).append("화\n");
        sb.append("제목: ").append(episode.getTitle()).append("\n");
        sb.append("본문:\n").append(episode.getContent()).append("\n\n");

        // 출력 형식 지시
        sb.append("위 정보를 바탕으로 새 회차에서 발견되는 충돌 가능성을 아래 형식의 JSON 배열로만 반환하세요:\n");
        sb.append("[{");
        sb.append("\"type\":\"CONFLICT_TYPE\",");
        sb.append("\"severity\":\"HIGH 또는 MEDIUM 또는 LOW\",");
        sb.append("\"title\":\"충돌 제목\",");
        sb.append("\"existingInfo\":\"기존 설정 내용\",");
        sb.append("\"currentEpisodeInfo\":\"현재 회차에서 발견된 내용\",");
        sb.append("\"description\":\"충돌 설명\",");
        sb.append("\"suggestion\":\"작가에게 전달하는 검토 제안\"");
        sb.append("}]");

        return sb.toString();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "[]";
        }
    }

    // AI 응답 파싱 — 실패하면 이용권 복구 대상인 실패 신호로 바꾼다(AI 응답 원문은 메시지에 담지 않음)
    private List<ConflictResultDto> parseAiResponse(String aiResponse) {
        List<ConflictResultDto> conflicts;
        try {
            conflicts = readConflicts(aiResponse);
        } catch (JsonProcessingException e) {
            throw AiExtractionFailure.fromParseException(e);
        }
        if (conflicts == null) {
            throw AiExtractionFailure.structureMismatch("root=null");
        }
        return conflicts;
    }

    // DB에 저장된 결과 파싱
    private List<ConflictResultDto> parseJson(String jsonText) {
        try {
            return readConflicts(jsonText);
        } catch (JsonProcessingException e) {
            log.warn("Stored conflict result parsing failed. exceptionType={}", e.getClass().getSimpleName());
            throw new IllegalArgumentException("저장된 충돌 감지 결과를 불러오지 못했습니다. 다시 분석해 주세요.");
        }
    }

    private List<ConflictResultDto> readConflicts(String jsonText) throws JsonProcessingException {
        // AI가 마크다운 코드블록(```json ... ```)을 포함하는 경우 제거
        String cleaned = jsonText.replaceAll("(?s)```json\\s*|```\\s*", "").trim();
        return objectMapper.readValue(cleaned, new TypeReference<List<ConflictResultDto>>() {});
    }

    // 충돌 목록을 JSON 문자열로 직렬화 — DB 저장용
    private String serializeConflicts(List<ConflictResultDto> conflicts) {
        try {
            return objectMapper.writeValueAsString(conflicts);
        } catch (Exception e) {
            throw new IllegalStateException("충돌 결과 직렬화에 실패했습니다.", e);
        }
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmailAndDeletedAtIsNull(email)
                .orElseThrow(() -> new IllegalArgumentException("사용자를 찾을 수 없습니다."));
    }

    private Episode findEpisodeById(Long episodeId) {
        return episodeRepository.findById(episodeId)
                .orElseThrow(() -> new IllegalArgumentException("회차를 찾을 수 없습니다."));
    }

    // episode → novel → user 체인으로 소유권 검증
    private void validateOwner(Novel novel, User user) {
        if (!novel.getUser().getId().equals(user.getId())) {
            throw new SecurityException("해당 회차에 대한 권한이 없습니다.");
        }
    }
}
