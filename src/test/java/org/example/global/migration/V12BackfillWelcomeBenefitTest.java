package org.example.global.migration;

import org.flywaydb.core.api.migration.Context;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

// 기존 회원 혜택 기간 채우기 — 실제 SQL을 H2에서 실행해 검증한다(표준 SQL만 사용하므로 MySQL과 동작이 같다).
class V12BackfillWelcomeBenefitTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private Connection connection;
    private Context context;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:h2:mem:v12;MODE=MySQL");
        execute("CREATE TABLE users (id BIGINT PRIMARY KEY, email VARCHAR(255), created_at TIMESTAMP(6), "
                + "updated_at TIMESTAMP(6), welcome_benefit_started_at TIMESTAMP(6), welcome_benefit_expires_at TIMESTAMP(6))");
        context = mock(Context.class);
        given(context.getConnection()).willReturn(connection);
    }

    @AfterEach
    void tearDown() throws Exception {
        connection.close(); // 인메모리 DB도 함께 사라진다
    }

    private void execute(String sql) throws Exception {
        try (Statement st = connection.createStatement()) {
            st.execute(sql);
        }
    }

    private void insertUser(long id, String createdAt) throws Exception {
        String value = createdAt == null ? "NULL" : "'" + createdAt + "'";
        execute("INSERT INTO users (id, email, created_at, updated_at) VALUES (" + id + ", 'u" + id + "', "
                + value + ", " + value + ")");
    }

    private LocalDateTime read(long id, String column) throws Exception {
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT " + column + " FROM users WHERE id = " + id)) {
            rs.next();
            return rs.getTimestamp(1) == null ? null : rs.getTimestamp(1).toLocalDateTime();
        }
    }

    private void assertBenefit(long id, String startedAt, String expiresAt) throws Exception {
        assertThat(read(id, "welcome_benefit_started_at")).isEqualTo(LocalDateTime.parse(startedAt));
        assertThat(read(id, "welcome_benefit_expires_at")).isEqualTo(LocalDateTime.parse(expiresAt));
    }

    @Test
    void 기준일_이전_가입자는_고정_기간을_이후_가입자는_가입일_기준_기간을_받는다() throws Exception {
        insertUser(1, "2026-07-01 09:00:00");
        insertUser(2, "2026-12-27 23:59:59");
        insertUser(3, "2026-12-28 00:00:00");
        insertUser(4, "2027-01-10 23:00:00"); // 배포가 늦어진 사이 가입
        insertUser(5, null);

        new V12__BackfillWelcomeBenefit(SEOUL).migrate(context);

        assertBenefit(1, "2026-12-28T00:00:00", "2027-01-27T00:00:00");
        assertBenefit(2, "2026-12-28T00:00:00", "2027-01-27T00:00:00");
        assertBenefit(3, "2026-12-28T00:00:00", "2027-01-27T00:00:00");
        assertBenefit(4, "2027-01-10T23:00:00", "2027-02-09T00:00:00");
        assertBenefit(5, "2026-12-28T00:00:00", "2027-01-27T00:00:00");
        // 실제 가입 일시와 수정 일시는 그대로다
        assertThat(read(1, "created_at")).isEqualTo(LocalDateTime.of(2026, 7, 1, 9, 0));
        assertThat(read(1, "updated_at")).isEqualTo(LocalDateTime.of(2026, 7, 1, 9, 0));
    }

    @Test
    void 가입_일시가_UTC로_저장된_서버에서도_KST_날짜로_판단한다() throws Exception {
        insertUser(1, "2026-12-27 14:59:59"); // KST 12-27 23:59:59
        insertUser(2, "2027-01-10 15:30:00"); // KST 01-11 00:30

        new V12__BackfillWelcomeBenefit(ZoneOffset.UTC).migrate(context);

        assertBenefit(1, "2026-12-28T00:00:00", "2027-01-27T00:00:00");
        assertBenefit(2, "2027-01-11T00:30:00", "2027-02-10T00:00:00");
    }

    @Test
    void 이미_설정된_혜택은_덮어쓰지_않고_다시_실행해도_바뀌지_않는다() throws Exception {
        insertUser(1, "2026-07-01 09:00:00");
        execute("UPDATE users SET welcome_benefit_started_at = '2026-12-01 00:00:00', "
                + "welcome_benefit_expires_at = '2026-12-31 00:00:00'");

        new V12__BackfillWelcomeBenefit(SEOUL).migrate(context);
        new V12__BackfillWelcomeBenefit(SEOUL).migrate(context);

        assertBenefit(1, "2026-12-01T00:00:00", "2026-12-31T00:00:00");
    }
}
