package org.example.domain.aiusage.service;

import jakarta.persistence.EntityManager;
import org.example.domain.aiusage.config.AiUsageLimitProperties;
import org.example.domain.aiusage.entity.AiDailyUsage;
import org.example.domain.aiusage.enums.AiFeatureType;
import org.example.domain.aiusage.enums.AiUsagePolicyType;
import org.example.domain.aiusage.policy.AiUsagePolicyResolver;
import org.example.domain.aiusage.repository.AiDailyUsageRepository;
import org.example.domain.user.entity.Provider;
import org.example.domain.user.entity.User;
import org.example.domain.user.policy.WelcomeBenefitPolicy;
import org.example.domain.user.repository.UserRepository;
import org.example.global.config.ClockConfig;
import org.example.global.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 이용권 예약(reserve)/해제(release)를 실제 DB(H2)의 조건부 UPDATE로 검증한다.
// 단일 스레드 테스트는 AiUsageServiceIntegrationTest와 같은 방식(직접 생성 + 테스트 트랜잭션 편승)을,
// 동시성 테스트는 실제 Spring 프록시가 적용된 빈(REQUIRES_NEW가 동작)을 사용한다.
@DataJpaTest
@Import({AiUsageService.class, AiDailyUsageRowInitializer.class, AiUsageLimitProperties.class,
        AiUsagePolicyResolver.class, WelcomeBenefitPolicy.class, ClockConfig.class})
class AiUsageReservationIntegrationTest {

    @Autowired
    private AiDailyUsageRepository aiDailyUsageRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private AiUsageService managedAiUsageService;
    @Autowired
    private EntityManager em;

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDate DAY = LocalDate.of(2026, 12, 15);

    @Autowired
    private PlatformTransactionManager transactionManager;

    // 혜택 정보가 없는 사용자 → 기본 이용권
    private Long persistUser() {
        return userRepository.save(newUser()).getId();
    }

    // 동시성 테스트용 — 다른 스레드(별도 트랜잭션)에서도 보이도록 즉시 커밋한다
    private Long commitUser() {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx.execute(status -> userRepository.save(newUser()).getId());
    }

    private User newUser() {
        return User.builder().email(UUID.randomUUID() + "@example.com").nickname("작가").provider(Provider.LOCAL).build();
    }

    private AiUsageService serviceAt(LocalDate date, int characterLimit) {
        AiUsageLimitProperties limits = new AiUsageLimitProperties();
        limits.getBasic().setCharacter(characterLimit);
        Clock clock = Clock.fixed(date.atStartOfDay(SEOUL).plusHours(12).toInstant(), SEOUL);
        WelcomeBenefitPolicy benefitPolicy = new WelcomeBenefitPolicy(clock);
        return new AiUsageService(aiDailyUsageRepository, new AiUsagePolicyResolver(limits, benefitPolicy),
                benefitPolicy, userRepository, new AiDailyUsageRowInitializer(aiDailyUsageRepository));
    }

    private int characterCount(Long userId, LocalDate date) {
        // 다른 스레드(별도 트랜잭션)가 바꾼 값을 읽어야 하므로 테스트 트랜잭션의 1차 캐시를 비운 뒤 다시 조회한다
        em.clear();
        return aiDailyUsageRepository.findByUserIdAndUsageDate(userId, date)
                .map(AiDailyUsage::getCharacterCount).orElse(0);
    }

    @Test
    void 예약은_1회를_차감하고_해제하면_원래대로_돌아온다() {
        Long userId = persistUser();
        AiUsageService service = serviceAt(DAY, 15);

        AiUsageReservation reservation = service.reserve(userId, AiFeatureType.CHARACTER_EXTRACTION);
        assertThat(characterCount(userId, DAY)).isEqualTo(1);

        assertThat(service.release(reservation)).isTrue();
        assertThat(characterCount(userId, DAY)).isZero();
    }

    @Test
    void 같은_예약을_두_번_해제해도_한_번만_복구된다() {
        Long userId = persistUser();
        AiUsageService service = serviceAt(DAY, 15);
        service.reserve(userId, AiFeatureType.CHARACTER_EXTRACTION);       // 이전 성공 요청 1회(확정)
        AiUsageReservation failed = service.reserve(userId, AiFeatureType.CHARACTER_EXTRACTION);

        assertThat(service.release(failed)).isTrue();
        assertThat(service.release(failed)).isFalse();

        // 성공 요청의 1회는 그대로 남는다
        assertThat(characterCount(userId, DAY)).isEqualTo(1);
    }

    @Test
    void 해제는_카운트를_음수로_만들지_않는다() {
        Long userId = persistUser();
        AiUsageService service = serviceAt(DAY, 15);
        AiUsageReservation reservation = service.reserve(userId, AiFeatureType.WORLDVIEW_EXTRACTION);
        service.release(reservation);

        // 카운트가 이미 0인 상태에서 (가상의) 다른 예약을 해제해도 0 미만으로 내려가지 않는다
        AiUsageReservation orphan = new AiUsageReservation(userId, AiFeatureType.WORLDVIEW_EXTRACTION, DAY, AiUsagePolicyType.BASIC);
        assertThat(service.release(orphan)).isFalse();
        assertThat(aiDailyUsageRepository.findByUserIdAndUsageDate(userId, DAY).orElseThrow().getWorldviewCount())
                .isZero();
    }

    @Test
    void 실패한_요청을_반복해도_이용권은_줄지_않고_성공한_요청만_1회_차감된다() {
        Long userId = persistUser();
        AiUsageService service = serviceAt(DAY, 1); // 남은 횟수 1회

        // 3번 연속 실패 — 매번 예약 후 해제
        for (int i = 0; i < 3; i++) {
            AiUsageReservation r = service.reserve(userId, AiFeatureType.CHARACTER_EXTRACTION);
            service.release(r);
        }
        assertThat(characterCount(userId, DAY)).isZero();

        // 재실행 성공 — 예약이 그대로 확정
        service.reserve(userId, AiFeatureType.CHARACTER_EXTRACTION);
        assertThat(characterCount(userId, DAY)).isEqualTo(1);

        // 남은 횟수를 모두 쓴 뒤에는 기존 제한 정책대로 차단된다
        assertThatThrownBy(() -> service.reserve(userId, AiFeatureType.CHARACTER_EXTRACTION))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void 처리_중_자정이_지나도_예약한_날짜의_사용량을_되돌린다() {
        Long userId = persistUser();
        AiUsageReservation reservation = serviceAt(DAY, 15).reserve(userId, AiFeatureType.CHARACTER_EXTRACTION);

        // 다음날 시계를 가진 서비스로 해제해도 예약 당시(DAY) 행이 복구된다
        assertThat(serviceAt(DAY.plusDays(1), 15).release(reservation)).isTrue();
        assertThat(characterCount(userId, DAY)).isZero();
    }

    @ParameterizedTest
    @EnumSource(AiFeatureType.class)
    void 모든_AI_기능은_실패하면_예약한_1회가_복구된다(AiFeatureType feature) {
        Long userId = persistUser();
        AiUsageService service = serviceAt(DAY, 15);
        service.reserve(userId, feature); // 성공한 요청 1회
        AiUsageReservation failed = service.reserve(userId, feature);

        assertThat(service.release(failed)).isTrue();
        assertThat(service.release(failed)).isFalse(); // 중복 복구 없음

        AiDailyUsage usage = aiDailyUsageRepository.findByUserIdAndUsageDate(userId, DAY).orElseThrow();
        assertThat(usage.getSummaryCount() + usage.getConflictCount() + usage.getCharacterCount()
                + usage.getWorldviewCount() + usage.getChatCount()).isEqualTo(1);
    }

    // 남은 횟수보다 많은 요청이 동시에 예약을 시도해도 성공은 남은 횟수만큼만 일어나고,
    // 그 요청들이 모두 실패해 해제되면 카운트는 정확히 0으로 돌아온다(음수·초과 없음).
    @Test
    void 동시_요청에서도_예약은_한도를_넘지_않고_해제_후_정확히_0이_된다() throws InterruptedException {
        Long userId = commitUser();
        int limit = 3; // 기본 이용권(character)
        int concurrentRequests = 40;

        ExecutorService pool = Executors.newFixedThreadPool(concurrentRequests);
        CountDownLatch ready = new CountDownLatch(concurrentRequests);
        CountDownLatch start = new CountDownLatch(1);
        List<AiUsageReservation> reservations = new CopyOnWriteArrayList<>();
        AtomicInteger blocked = new AtomicInteger();

        for (int i = 0; i < concurrentRequests; i++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    reservations.add(managedAiUsageService.reserve(userId, AiFeatureType.CHARACTER_EXTRACTION));
                } catch (BusinessException e) {
                    blocked.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        ready.await();
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        assertThat(reservations).hasSize(limit);
        assertThat(blocked.get()).isEqualTo(concurrentRequests - limit);
        LocalDate today = reservations.get(0).getUsageDate();
        assertThat(characterCount(userId, today)).isEqualTo(limit);

        // 예약한 요청이 모두 실패했다고 가정하고 동시에 해제
        ExecutorService releasePool = Executors.newFixedThreadPool(limit);
        AtomicInteger restored = new AtomicInteger();
        for (AiUsageReservation r : reservations) {
            releasePool.submit(() -> {
                if (managedAiUsageService.release(r)) restored.incrementAndGet();
            });
        }
        releasePool.shutdown();
        assertThat(releasePool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        assertThat(restored.get()).isEqualTo(limit);
        assertThat(characterCount(userId, today)).isZero();
    }
}
