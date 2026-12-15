package org.example.domain.episode.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.domain.episode.dto.EpisodeBriefResponseDto;
import org.example.domain.episode.dto.EpisodeCreateRequestDto;
import org.example.domain.episode.dto.EpisodeListItemResponseDto;
import org.example.domain.episode.dto.EpisodeResponseDto;
import org.example.domain.episode.dto.EpisodeUpdateRequestDto;
import org.example.domain.episode.service.EpisodeService;
import org.example.global.common.ApiResponse;
import org.example.global.common.PageResponseDto;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "회차", description = "회차(Episode) 생성 / 조회 / 수정 / 삭제")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
public class EpisodeController {

    private final EpisodeService episodeService;

    @Operation(summary = "회차 생성", description = "작품에 새로운 회차를 추가합니다. 같은 작품 내 회차 번호는 중복될 수 없습니다.")
    @PostMapping("/api/novels/{novelId}/episodes")
    public ResponseEntity<ApiResponse> createEpisode(
            @AuthenticationPrincipal UserDetails userDetails,
            @PathVariable Long novelId,
            @Valid @RequestBody EpisodeCreateRequestDto dto) {
        EpisodeResponseDto response = episodeService.createEpisode(userDetails.getUsername(), novelId, dto);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.of("회차 생성 성공", response));
    }

    // 하위 호환용으로 유지 — 프론트엔드는 /episodes/paged 로 전환했지만, 배포 시점 차이로 이전 버전
    // 프론트엔드가 잠시 남아 있어도 깨지지 않도록 응답 구조를 바꾸지 않는다. 신규 화면에서는 사용하지 않는다.
    @Deprecated
    @Operation(summary = "회차 목록 전체 조회 (Deprecated)",
            description = "작품의 전체 회차 목록을 본문 포함, 회차 번호 오름차순으로 반환합니다. "
                    + "하위 호환을 위해 유지되며, 목록 화면은 GET /api/novels/{novelId}/episodes/paged 를 사용하세요.",
            deprecated = true)
    @GetMapping("/api/novels/{novelId}/episodes")
    public ResponseEntity<ApiResponse> getEpisodes(
            @AuthenticationPrincipal UserDetails userDetails,
            @PathVariable Long novelId) {
        List<EpisodeResponseDto> response = episodeService.getEpisodes(userDetails.getUsername(), novelId);
        return ResponseEntity.ok(ApiResponse.of("회차 목록 조회 성공", response));
    }

    @Operation(summary = "회차 목록 페이지 조회",
            description = "회차 관리 목록용. 최신 회차(회차 번호 내림차순)부터 요청한 페이지의 회차만 본문 없이 반환합니다. "
                    + "page는 0부터 시작하며, size는 1~" + EpisodeService.MAX_PAGE_SIZE + " (기본 "
                    + EpisodeService.DEFAULT_PAGE_SIZE + ")입니다.")
    @GetMapping("/api/novels/{novelId}/episodes/paged")
    public ResponseEntity<ApiResponse> getEpisodePage(
            @AuthenticationPrincipal UserDetails userDetails,
            @PathVariable Long novelId,
            @Parameter(description = "페이지 번호 (0부터 시작)", example = "0")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "페이지 크기 (1~50)", example = "8")
            @RequestParam(defaultValue = "" + EpisodeService.DEFAULT_PAGE_SIZE) int size) {
        PageResponseDto<EpisodeListItemResponseDto> response =
                episodeService.getEpisodePage(userDetails.getUsername(), novelId, page, size);
        return ResponseEntity.ok(ApiResponse.of("회차 목록 페이지 조회 성공", response));
    }

    @Operation(summary = "회차 목록 간략 조회",
            description = "본문(content) 없이 회차 ID·번호·제목만 회차 번호 오름차순으로 반환합니다. "
                    + "회차 작성/수정 화면의 '이전 회차' 참고 패널에서 사용합니다. "
                    + "beforeEpisodeNumber를 주면 그 번호보다 앞선 회차만, 생략하면 전체 회차를 반환합니다.")
    @GetMapping("/api/novels/{novelId}/episodes/brief")
    public ResponseEntity<ApiResponse> getEpisodeBriefs(
            @AuthenticationPrincipal UserDetails userDetails,
            @PathVariable Long novelId,
            @Parameter(description = "이 회차 번호보다 앞선 회차만 조회 (생략 시 전체)", example = "120")
            @RequestParam(required = false) Integer beforeEpisodeNumber) {
        List<EpisodeBriefResponseDto> response =
                episodeService.getEpisodeBriefs(userDetails.getUsername(), novelId, beforeEpisodeNumber);
        return ResponseEntity.ok(ApiResponse.of("회차 목록 간략 조회 성공", response));
    }

    @Operation(summary = "회차 상세 조회", description = "회차 ID로 상세 내용을 조회합니다. 본인 작품의 회차만 조회 가능합니다.")
    @GetMapping("/api/episodes/{episodeId}")
    public ResponseEntity<ApiResponse> getEpisode(
            @AuthenticationPrincipal UserDetails userDetails,
            @PathVariable Long episodeId) {
        EpisodeResponseDto response = episodeService.getEpisode(userDetails.getUsername(), episodeId);
        return ResponseEntity.ok(ApiResponse.of("회차 상세 조회 성공", response));
    }

    @Operation(summary = "회차 수정", description = "회차 정보를 수정합니다. 본인 작품의 회차만 수정 가능합니다.")
    @PatchMapping("/api/episodes/{episodeId}")
    public ResponseEntity<ApiResponse> updateEpisode(
            @AuthenticationPrincipal UserDetails userDetails,
            @PathVariable Long episodeId,
            @Valid @RequestBody EpisodeUpdateRequestDto dto) {
        EpisodeResponseDto response = episodeService.updateEpisode(userDetails.getUsername(), episodeId, dto);
        return ResponseEntity.ok(ApiResponse.of("회차 수정 성공", response));
    }

    @Operation(summary = "회차 삭제", description = "회차를 삭제합니다. 본인 작품의 회차만 삭제 가능합니다.")
    @DeleteMapping("/api/episodes/{episodeId}")
    public ResponseEntity<ApiResponse> deleteEpisode(
            @AuthenticationPrincipal UserDetails userDetails,
            @PathVariable Long episodeId) {
        episodeService.deleteEpisode(userDetails.getUsername(), episodeId);
        return ResponseEntity.ok(ApiResponse.of("회차 삭제 성공"));
    }
}
