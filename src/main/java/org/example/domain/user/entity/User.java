package org.example.domain.user.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.example.global.common.BaseEntity;

import java.time.LocalDateTime;

@Entity
@Table(
    name = "users",
    indexes = {
        // OAuth 로그인 시 findByProviderAndProviderIdAndDeletedAtIsNull 등 조회 성능 보장
        @Index(name = "idx_users_provider_provider_id", columnList = "provider, provider_id")
    }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 실제 유니크 보장은 DB의 생성 컬럼 부분 유니크 인덱스(uq_users_email_active_key, V5 마이그레이션)로 이전했다.
    // 탈퇴 회원의 이메일 값은 계속 남겨두되, 활성 회원끼리만 유일하도록 해 재가입(새 User 생성)을 허용하기 위함이다.
    @Column(nullable = false)
    private String email;

    @Column // Google 회원은 null
    private String password;

    @Column(nullable = false)
    private String nickname;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Provider provider;

    @Column
    private String providerId; // Google sub ID, LOCAL이면 null

    // 향후 Premium 구독 도입을 위한 플랜 필드
    // 현재 FREE는 저장 제한이 없는 상태이며, 제한은 향후 구현 예정
    // columnDefinition의 DEFAULT 'FREE'는 기존 DB 행에 컬럼 추가 시 NULL 없이 마이그레이션되도록 보장
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "VARCHAR(50) DEFAULT 'FREE'")
    private Plan plan = Plan.FREE;

    // 이메일 소유 인증 완료 여부.
    // - LOCAL 회원가입: EmailVerificationService의 인증 통과 후에만 User가 생성되므로 항상 true로 저장
    // - GOOGLE/KAKAO 회원가입: OAuth 제공자가 이메일 소유를 이미 검증한 것으로 간주하여 true로 저장
    // columnDefinition의 DEFAULT TRUE는 이메일 인증 기능 도입 이전에 가입된 기존 계정이
    // 컬럼 추가 후에도 로그인 불가 상태가 되지 않도록 보장
    @Column(nullable = false, columnDefinition = "BOOLEAN DEFAULT TRUE")
    private boolean emailVerified;

    // Refresh Token 재발급 API 검증용 — 로그인/재발급 시 갱신하고, 로그아웃 시 null로 초기화
    @Column(length = 512)
    private String refreshToken;

    // 회원 탈퇴 시각. null이면 정상 회원, 값이 있으면 탈퇴한 회원으로 간주한다(소프트 삭제).
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    // 신규 가입자 혜택(확대된 AI 하루 이용권) 기간 — KST 기준 시각이며 종료 시각은 포함하지 않는다.
    // 실제 가입 일시(createdAt)와 독립적으로 관리하고, 혜택이 끝난 뒤에도 이력으로 남긴다. null이면 기본 이용권.
    // 계산과 판단은 WelcomeBenefitPolicy가 담당한다.
    @Column(name = "welcome_benefit_started_at")
    private LocalDateTime welcomeBenefitStartedAt;

    @Column(name = "welcome_benefit_expires_at")
    private LocalDateTime welcomeBenefitExpiresAt;

    @Builder
    private User(String email, String password, String nickname, Provider provider, String providerId) {
        this.email = email;
        this.password = password;
        this.nickname = nickname;
        this.provider = provider != null ? provider : Provider.LOCAL;
        this.providerId = providerId;
        this.plan = Plan.FREE; // 모든 신규 회원은 FREE로 시작
        this.emailVerified = true; // User는 이메일 인증(또는 OAuth 검증) 완료 후에만 생성됨
    }

    // 혜택 기간은 한 번만 설정된다. 이미 값이 있으면 무시해 재지급·연장·초기화를 막는다.
    public void startWelcomeBenefit(LocalDateTime startedAt, LocalDateTime expiresAt) {
        if (this.welcomeBenefitStartedAt != null || this.welcomeBenefitExpiresAt != null) {
            return;
        }
        this.welcomeBenefitStartedAt = startedAt;
        this.welcomeBenefitExpiresAt = expiresAt;
    }

    public void updateRefreshToken(String refreshToken) {
        this.refreshToken = refreshToken;
    }

    public void clearRefreshToken() {
        this.refreshToken = null;
    }

    // 비밀번호 재설정 완료 시 새 암호화 비밀번호로 교체 (평문은 이 메서드에 도달하기 전 PasswordEncoder로 암호화되어야 함)
    public void updatePassword(String encodedPassword) {
        this.password = encodedPassword;
    }

    // 회원 탈퇴 처리: 탈퇴 시각을 기록하고, 탈퇴 이후 기존 Refresh Token으로 재발급받지 못하도록 즉시 제거한다.
    public void withdraw() {
        this.deletedAt = LocalDateTime.now();
        this.refreshToken = null;
    }

    public boolean isWithdrawn() {
        return this.deletedAt != null;
    }
}
