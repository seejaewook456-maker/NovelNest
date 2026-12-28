package org.example.global.migration;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

// 이미 가입한 회원의 신규 가입자 혜택 기간을 채우는 Flyway Java 마이그레이션(V11에서 추가한 컬럼 대상).
//
// - 2026-12-28 00:00(KST) 이전 가입: 2026-12-28 00:00 ~ 2027-01-27 00:00(KST)로 고정.
//   배포/실행 시각과 무관한 상수라 배포가 늦어져도 종료일이 바뀌지 않는다.
// - 그 이후 가입: 실제 가입 시각부터, 가입일을 포함한 30일.
// - 이미 혜택 정보가 있는 행은 건드리지 않고, created_at / updated_at 등 다른 컬럼은 변경하지 않는다.
//
// SQL이 아니라 Java로 작성한 이유: created_at은 KST가 아니라 "서버 JVM 기본 시간대"의 시각으로 저장되고
// (JPA Auditing의 LocalDateTime.now()), JDBC URL의 serverTimezone 설정에 따라 DB에 적히는 값도 달라질 수 있다.
// SQL만으로는 이 두 가지를 알 수 없지만, 애플리케이션과 같은 JVM에서 Hibernate와 같은 방식(Timestamp)으로
// 읽고 쓰면 어떤 설정이든 엔티티가 읽는 값과 정확히 일치한다.
//
// 이미 적용된 마이그레이션의 동작이 나중에 바뀌지 않도록, 정책 클래스를 참조하지 않고 값을 직접 적어 둔다.
@Slf4j
@Component
public class V12__BackfillWelcomeBenefit extends BaseJavaMigration {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int BENEFIT_DAYS = 30;
    private static final LocalDateTime EXISTING_USER_START = LocalDate.of(2026, 12, 28).atStartOfDay();
    private static final LocalDateTime EXISTING_USER_EXPIRES = LocalDate.of(2027, 1, 27).atStartOfDay();

    private static final String UPDATE_ONE =
            "UPDATE users SET welcome_benefit_started_at = ?, welcome_benefit_expires_at = ? " +
            "WHERE id = ? AND welcome_benefit_started_at IS NULL AND welcome_benefit_expires_at IS NULL";

    // created_at이 저장된 시간대
    private final ZoneId createdAtZone;

    public V12__BackfillWelcomeBenefit() {
        this(ZoneId.systemDefault());
    }

    // 테스트에서 서버 시간대가 UTC인 환경을 재현하기 위한 생성자
    V12__BackfillWelcomeBenefit(ZoneId createdAtZone) {
        this.createdAtZone = createdAtZone;
    }

    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        Map<Long, LocalDateTime> targets = findTargets(connection);

        int existing = 0;
        try (PreparedStatement ps = connection.prepareStatement(UPDATE_ONE)) {
            for (Map.Entry<Long, LocalDateTime> target : targets.entrySet()) {
                LocalDateTime joinedAt = toSeoul(target.getValue());
                LocalDateTime startedAt = EXISTING_USER_START;
                LocalDateTime expiresAt = EXISTING_USER_EXPIRES;
                if (joinedAt == null || joinedAt.isBefore(EXISTING_USER_START)) {
                    existing++;
                } else {
                    startedAt = joinedAt;
                    expiresAt = joinedAt.toLocalDate().plusDays(BENEFIT_DAYS).atStartOfDay();
                }
                ps.setTimestamp(1, Timestamp.valueOf(startedAt));
                ps.setTimestamp(2, Timestamp.valueOf(expiresAt));
                ps.setLong(3, target.getKey());
                ps.addBatch();
            }
            if (!targets.isEmpty()) {
                ps.executeBatch();
            }
        }
        log.info("Welcome benefit backfilled. existingUsers={}, newUsers={}, createdAtZone={}",
                existing, targets.size() - existing, createdAtZone);
    }

    private Map<Long, LocalDateTime> findTargets(Connection connection) throws SQLException {
        Map<Long, LocalDateTime> targets = new LinkedHashMap<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT id, created_at FROM users " +
                "WHERE welcome_benefit_started_at IS NULL AND welcome_benefit_expires_at IS NULL ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Timestamp createdAt = rs.getTimestamp("created_at");
                targets.put(rs.getLong("id"), createdAt != null ? createdAt.toLocalDateTime() : null);
            }
        }
        return targets;
    }

    private LocalDateTime toSeoul(LocalDateTime createdAt) {
        return createdAt == null ? null
                : createdAt.atZone(createdAtZone).withZoneSameInstant(SEOUL).toLocalDateTime();
    }
}
