package org.example.global.common;

import lombok.Getter;
import org.springframework.data.domain.Page;

import java.util.List;

// 페이지네이션 공통 응답 DTO.
// Spring Data의 Page 객체를 그대로 JSON으로 내보내면 pageable/sort 같은 내부 구현 필드가 노출되고,
// Spring 버전에 따라 JSON 구조가 바뀔 수 있다(실제로 Spring Data 3.3부터 경고가 출력됨).
// 프론트엔드가 의존하는 필드만 고정해 두어 API 응답 구조를 안정적으로 유지한다.
@Getter
public class PageResponseDto<T> {

    private final List<T> content;
    // 0부터 시작하는 현재 페이지 번호 (프론트엔드는 +1 해서 1페이지부터 표시)
    private final int page;
    private final int size;
    private final long totalElements;
    private final int totalPages;
    private final boolean first;
    private final boolean last;

    private PageResponseDto(List<T> content, int page, int size, long totalElements,
                            int totalPages, boolean first, boolean last) {
        this.content = content;
        this.page = page;
        this.size = size;
        this.totalElements = totalElements;
        this.totalPages = totalPages;
        this.first = first;
        this.last = last;
    }

    public static <T> PageResponseDto<T> from(Page<T> page) {
        return new PageResponseDto<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast()
        );
    }
}
