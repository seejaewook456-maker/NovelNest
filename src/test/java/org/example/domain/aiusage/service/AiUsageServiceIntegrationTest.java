package org.example.domain.aiusage.service;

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
import org.example.global.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 실제 DB(H2, ai_daily_usages 테이블)를 사용해 원자적 조건부 UPDATE의 실제 동작을 검증한다.
// @DataJpaTest는 클래스패스의 H2를 자동으로 인메모리 DB로 구성해준다(src/test/resources/application.yml
// 에서 Flyway는 꺼두고 Hibernate가 엔티티 기준으로 스키마를 즉석 생성하도록 했다).
//
// 대부분의 테스트는 serviceAt(...)으로 AiUsageService를 직접 new해서 쓴다 — @DataJpaTest는 테스트
// 메서드 전체를 하나의 트랜잭션으로 감싸므로(끝나면 롤백), 같은 스레드에서 순차 호출하는 한
// @Modifying 쿼리도 그 트랜잭션에 자연스럽게 편승해 정상 동작하고, 조건부 UPDATE의 실제 SQL 동작을
// 그대로 검증할 수 있다. 다만 이 방식은 AiUsageService가 Spring 빈이 아니므로 @Transactional이
// 실제로 적용되지 않는다는 뜻이기도 하다(단일 스레드에서는 결과에 차이가 없다).
// 반면 동시성 테스트는 별도 스레드에서 호출하므로 테스트 메서드의 트랜잭션에 편승할 수 없어
// TransactionRequiredException이 발생한다 — 그래서 그 테스트만 @Import로 실제 Spring이 관리하는
// (프록시가 적용되어 @Transactional(REQUIRES_NEW)가 진짜로 동작하는) 빈을 사용한다.
@DataJpaTest
@Import({AiUsageService.class, AiDailyUsageRowInitializer.class, AiUsageLimitProperties.class,
        AiUsagePolicyResolver.class, WelcomeBenefitPolicy.class, ClockConfig.class})
class AiUsageServiceIntegrationTest {

    @Autowired
    private AiDailyUsageRepository aiDailyUsageRepository;
    @Autowired
    private UserRepository userRepository;
    // 동시성 테스트 전용 — 실제 Spring 프록시가 적용된 빈이라 @Transactional(REQUIRES_NEW)이 정말로 동작한다.
    @Autowired
    private AiUsageService managedAiUsageService;

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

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

    private AiUsageService serviceAt(LocalDateTime seoulTime, AiUsageLimitProperties limits) {
        // 서버 시간대가 UTC여도 KST로 판단하는지 함께 검증하기 위해 Clock의 시간대는 일부러 UTC로 둔다
        Clock clock = Clock.fixed(seoulTime.atZone(SEOUL).toInstant(), ZoneOffset.UTC);
        WelcomeBenefitPolicy benefitPolicy = new WelcomeBenefitPolicy(clock);
        return new AiUsageService(aiDailyUsageRepository, new AiUsagePolicyResolver(limits, benefitPolicy),
                benefitPolicy, userRepository, new AiDailyUsageRowInitializer(aiDailyUsageRepository));
    }

    private AiUsageService serviceAt(LocalDate date, AiUsageLimitProperties limits) {
        return serviceAt(date.atTime(12, 0), limits);
    }

    private AiUsageLimitProperties defaultLimits() {
        return new AiUsageLimitProperties();
    }

    // 기존 가입자와 같은 혜택 기간(2026-12-28 ~ 2027-01-27 00:00 미포함)을 가진 사용자
    private Long persistBenefitUser() {
        User user = newUser();
        user.startWelcomeBenefit(LocalDateTime.of(2026, 12, 28, 0, 0), LocalDateTime.of(2027, 1, 27, 0, 0));
        return userRepository.save(user).getId();
    }

    private void assertLimit(AiUsageService service, Long userId, AiFeatureType feature, int limit) {
        for (int i = 0; i < limit; i++) {
            service.reserve(userId, feature);
        }
        assertThatThrownBy(() -> service.reserve(userId, feature))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> assertThat(((BusinessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.AI_DAILY_FEATURE_LIMIT_EXCEEDED));
    }

    // 한 기능을 모두 써도 다른 기능은 자기 한도를 그대로 쓸 수 있어야 하므로, 같은 사용자로 연달아 검증한다
    @ParameterizedTest
    @CsvSource({"false,3,3,3,3,5", "true,10,10,10,10,20"})
    void 정책별_한도까지만_실행되고_기능별로_독립적이다(boolean benefit, int summary, int conflict,
                                           int character, int worldview, int chat) {
        Long userId = benefit ? persistBenefitUser() : persistUser();
        AiUsageService service = serviceAt(LocalDate.of(2027, 1, 10), defaultLimits());

        assertLimit(service, userId, AiFeatureType.EPISODE_SUMMARY, summary);
        assertLimit(service, userId, AiFeatureType.CONFLICT_DETECTION, conflict);
        assertLimit(service, userId, AiFeatureType.CHARACTER_EXTRACTION, character);
        assertLimit(service, userId, AiFeatureType.WORLDVIEW_EXTRACTION, worldview);
        assertLimit(service, userId, AiFeatureType.AI_CHAT, chat);
    }

    // 조회와 실제 실행 제한이 경계 시각에서 항상 같은 정책을 쓰는지 확인한다
    @ParameterizedTest
    @CsvSource({
            "2026-12-28T00:00:00,WELCOME,10,30",
            "2026-12-29T00:00:00,WELCOME,10,29",
            "2027-01-26T23:59:59,WELCOME,10,1",
            "2027-01-27T00:00:00,BASIC,3,0",
            "2027-01-27T00:00:01,BASIC,3,0"})
    void 혜택_종료_시점부터_조회와_실행_모두_기본_이용권으로_전환된다(LocalDateTime now, AiUsagePolicyType policy,
                                                      int limit, int remainingDays) {
        Long userId = persistBenefitUser();
        AiUsageService service = serviceAt(now, defaultLimits());

        var response = service.getDailyUsage(userRepository.findById(userId).orElseThrow().getEmail());
        assertThat(response.getPolicy()).isEqualTo(policy);
        assertThat(response.getWelcomeBenefit().isActive()).isEqualTo(policy == AiUsagePolicyType.WELCOME);
        assertThat(response.getWelcomeBenefit().getRemainingDays()).isEqualTo(remainingDays);
        assertThat(response.getWelcomeBenefit().getExpiresAt()).isEqualTo("2027-01-27T00:00:00+09:00");
        assertThat(response.getSummary().getLimit()).isEqualTo(limit);
        assertThat(response.getSummary().getBasicLimit()).isEqualTo(3);
        assertThat(response.getChat().getBasicLimit()).isEqualTo(5);
        assertThat(response.getNextResetAt().toLocalDateTime())
                .isEqualTo(now.toLocalDate().plusDays(1).atStartOfDay());

        assertLimit(service, userId, AiFeatureType.EPISODE_SUMMARY, limit);
    }

    @Test
    void 혜택_마지막_날_시작한_요청이_자정_후_실패하면_마지막_날_사용량이_복구된다() {
        Long userId = persistBenefitUser();
        AiUsageReservation reservation = serviceAt(LocalDateTime.of(2027, 1, 26, 23, 59, 59), defaultLimits())
                .reserve(userId, AiFeatureType.AI_CHAT);
        AiUsageService nextDay = serviceAt(LocalDateTime.of(2027, 1, 27, 0, 0, 5), defaultLimits());
        nextDay.reserve(userId, AiFeatureType.AI_CHAT);

        assertThat(nextDay.release(reservation)).isTrue();

        assertThat(aiDailyUsageRepository.findByUserIdAndUsageDate(userId, LocalDate.of(2027, 1, 26))
                .orElseThrow().getChatCount()).isZero();
        assertThat(aiDailyUsageRepository.findByUserIdAndUsageDate(userId, LocalDate.of(2027, 1, 27))
                .orElseThrow().getChatCount()).isEqualTo(1);
    }

    @Test
    void Asia_Seoul_기준_날짜가_바뀌면_새_날짜로_다시_사용할_수_있다() {
        Long userId = persistUser();
        AiUsageLimitProperties limits = defaultLimits();
        limits.getBasic().setSummary(1); // 하루 1회로 좁혀 경계를 쉽게 확인

        AiUsageService day1Service = serviceAt(LocalDate.of(2026, 7, 29), limits);
        day1Service.reserve(userId, AiFeatureType.EPISODE_SUMMARY);
        assertThatThrownBy(() -> day1Service.reserve(userId, AiFeatureType.EPISODE_SUMMARY))
                .isInstanceOf(BusinessException.class);

        // 다음날(Asia/Seoul 기준)로 넘어간 새 Clock으로 같은 사용자가 다시 호출 — 새 행이 생성되어 허용되어야 한다.
        AiUsageService day2Service = serviceAt(LocalDate.of(2026, 7, 30), limits);
        day2Service.reserve(userId, AiFeatureType.EPISODE_SUMMARY);

        AiDailyUsage day1Usage = aiDailyUsageRepository.findByUserIdAndUsageDate(userId, LocalDate.of(2026, 7, 29)).orElseThrow();
        AiDailyUsage day2Usage = aiDailyUsageRepository.findByUserIdAndUsageDate(userId, LocalDate.of(2026, 7, 30)).orElseThrow();
        assertThat(day1Usage.getSummaryCount()).isEqualTo(1);
        assertThat(day2Usage.getSummaryCount()).isEqualTo(1);
    }

    @Test
    void 다른_사용자의_사용량은_서로_섞이지_않는다() {
        AiUsageService service = serviceAt(LocalDate.of(2026, 7, 29), defaultLimits());
        Long userA = persistUser();
        Long userB = persistUser();

        service.reserve(userA, AiFeatureType.EPISODE_SUMMARY);
        service.reserve(userA, AiFeatureType.EPISODE_SUMMARY);
        service.reserve(userB, AiFeatureType.EPISODE_SUMMARY);

        AiDailyUsage usageA = aiDailyUsageRepository.findByUserIdAndUsageDate(userA, LocalDate.of(2026, 7, 29)).orElseThrow();
        AiDailyUsage usageB = aiDailyUsageRepository.findByUserIdAndUsageDate(userB, LocalDate.of(2026, 7, 29)).orElseThrow();
        assertThat(usageA.getSummaryCount()).isEqualTo(2);
        assertThat(usageB.getSummaryCount()).isEqualTo(1);
    }

    // 동시 요청에서도 제한을 초과하지 않는지 — 같은 사용자에 대해 한도(AiUsageLimitProperties 기본값인
    // 기본 이용권 summary=3)보다 많은(50) 스레드가 동시에 reserve를 호출해도, 성공은 정확히 한도만큼만
    // 일어나야 한다. 실제 스레드 풀에서 실행되므로 Spring이 관리하는(=@Transactional이 실제로 적용되는)
    // managedAiUsageService를 사용한다.
    @Test
    void 동시_요청에서도_제한_횟수를_초과하지_않는다() throws InterruptedException {
        Long userId = commitUser();
        int limit = 3; // 기본 이용권(summary)
        int concurrentRequests = 50;

        ExecutorService executor = Executors.newFixedThreadPool(concurrentRequests);
        CountDownLatch readyLatch = new CountDownLatch(concurrentRequests);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger successCount = new AtomicInteger();
        AtomicInteger blockedCount = new AtomicInteger();

        List<Throwable> unexpected = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        List<Runnable> tasks = IntStream.range(0, concurrentRequests)
                .mapToObj(i -> (Runnable) () -> {
                    readyLatch.countDown();
                    try {
                        startLatch.await();
                        managedAiUsageService.reserve(userId, AiFeatureType.EPISODE_SUMMARY);
                        successCount.incrementAndGet();
                    } catch (BusinessException e) {
                        blockedCount.incrementAndGet();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } catch (Throwable t) {
                        unexpected.add(t);
                    }
                })
                .collect(Collectors.toList());

        tasks.forEach(executor::submit);
        readyLatch.await(5, TimeUnit.SECONDS); // 모든 스레드가 동시에 출발할 수 있도록 대기
        startLatch.countDown();
        executor.shutdown();
        assertThat(executor.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

        if (!unexpected.isEmpty()) {
            unexpected.forEach(Throwable::printStackTrace);
        }
        assertThat(unexpected).isEmpty();
        assertThat(successCount.get()).isEqualTo(limit);
        assertThat(blockedCount.get()).isEqualTo(concurrentRequests - limit);

        // managedAiUsageService는 실제 시스템 Clock(Asia/Seoul)을 쓰므로 오늘 날짜로 조회한다.
        LocalDate today = LocalDate.now(SEOUL);
        AiDailyUsage usage = aiDailyUsageRepository.findByUserIdAndUsageDate(userId, today).orElseThrow();
        assertThat(usage.getSummaryCount()).isEqualTo(limit);
    }
}
