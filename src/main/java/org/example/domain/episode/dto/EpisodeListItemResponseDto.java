package org.example.domain.episode.dto;

import lombok.Getter;

import java.time.LocalDateTime;

// 회차 관리 목록(페이지 단위 조회) 전용 DTO.
// 본문(content)을 필드로 갖지 않을 뿐 아니라, Repository의 JPQL 생성자 표현식
// (select new ...EpisodeListItemResponseDto(...))으로 직접 만들어지므로
// DB에서도 본문 컬럼을 SELECT하지 않는다. — Entity를 읽은 뒤 본문을 버리는 방식과 달리
// DB 조회량·전송량·메모리 사용량 모두에서 본문 비용이 발생하지 않는다.
@Getter
public class EpisodeListItemResponseDto {

    private final Long id;
    private final int episodeNumber;
    private final String title;
    private final LocalDateTime createdAt;
    private final LocalDateTime updatedAt;

    // JPQL 생성자 표현식에서 호출되므로 public이어야 하고, 파라미터 순서/타입이 쿼리와 일치해야 한다.
    public EpisodeListItemResponseDto(Long id, int episodeNumber, String title,
                                      LocalDateTime createdAt, LocalDateTime updatedAt) {
        this.id = id;
        this.episodeNumber = episodeNumber;
        this.title = title;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }
}
