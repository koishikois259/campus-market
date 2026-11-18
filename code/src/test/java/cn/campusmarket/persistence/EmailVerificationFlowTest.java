package cn.campusmarket.persistence;

import static cn.campusmarket.user.domain.EmailVerification.Result.ALREADY_VERIFIED;
import static cn.campusmarket.user.domain.EmailVerification.Result.ATTEMPTS_EXHAUSTED;
import static cn.campusmarket.user.domain.EmailVerification.Result.EXPIRED;
import static cn.campusmarket.user.domain.EmailVerification.Result.VERIFIED;
import static cn.campusmarket.user.domain.EmailVerification.Result.WRONG_CODE;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.CampusMarketApplication;
import cn.campusmarket.user.application.AccountRoleService;
import cn.campusmarket.user.application.AccountSignInService;
import cn.campusmarket.user.application.EmailCodeSender;
import cn.campusmarket.user.application.EmailVerificationService;
import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.UserRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(
        named = "CAMPUS_MARKET_TEST_DB_URL",
        matches = "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/campus_market_test")
class EmailVerificationFlowTest {
    private final String email = UUID.randomUUID() + "@example.edu";
    private final String adminEmail = UUID.randomUUID() + "@example.edu";
    private final MutableClock clock = new MutableClock();
    private final RecordingSender sender = new RecordingSender();
    private ConfigurableApplicationContext app;

    @BeforeEach
    void startApplication() {
        String testKey = Base64.getEncoder().encodeToString(new byte[32]);
        app =
                new SpringApplicationBuilder(CampusMarketApplication.class)
                        .web(WebApplicationType.NONE)
                        .initializers(
                                (GenericApplicationContext context) -> {
                                    context.registerBean(
                                            Clock.class,
                                            () -> clock,
                                            definition -> definition.setPrimary(true));
                                    context.registerBean(EmailCodeSender.class, () -> sender);
                                })
                        .run(
                                "--spring.datasource.url="
                                        + System.getenv("CAMPUS_MARKET_TEST_DB_URL"),
                                "--spring.datasource.username=${CAMPUS_MARKET_TEST_DB_USER}",
                                "--spring.datasource.password=${CAMPUS_MARKET_TEST_DB_PASSWORD}",
                                "--campus.market.school.email.domains=example.edu",
                                "--campus.market.email.verification.key=" + testKey);
    }

    @AfterEach
    void cleanUp() {
        if (app != null && app.isActive()) {
            try {
                var jdbc = app.getBean(JdbcTemplate.class);
                jdbc.update(
                        "DELETE FROM email_verification_history WHERE email IN (?, ?)",
                        email,
                        adminEmail);
                jdbc.update("DELETE FROM market_user WHERE email IN (?, ?)", email, adminEmail);
            } finally {
                app.close();
            }
        }
    }

    @Test
    void verifiedEmailCreatesOneOrdinaryAccountAndLaterSignsInToTheSameAccount() {
        assertTrue(signIn().signInOrRegister(email, "000000").account().isEmpty());
        service().requestCode(email);
        String originalCode = sender.code.get();
        String wrongCode = "000000".equals(originalCode) ? "000001" : "000000";
        var wrong = signIn().signInOrRegister(email, wrongCode);
        assertEquals(Optional.of(WRONG_CODE), wrong.verification());
        assertTrue(wrong.account().isEmpty());
        assertEquals(0, countAccountsFor(email));

        var registered =
                signIn().signInOrRegister(" " + email.toUpperCase(Locale.ROOT) + " ", originalCode);
        assertEquals(Optional.of(VERIFIED), registered.verification());
        var account = registered.account().orElseThrow();
        assertEquals(Set.of(UserRole.BUYER, UserRole.SELLER), account.roles());
        assertEquals(
                Optional.of(ALREADY_VERIFIED),
                signIn().signInOrRegister(email, originalCode).verification());

        clock.advance(Duration.ofSeconds(60));
        service().requestCode(email);
        assertEquals(
                account,
                signIn().signInOrRegister(email, sender.code.get()).account().orElseThrow());
        assertEquals(1, countAccountsFor(email));
    }

    @Test
    void accountCreationAndCodeConsumptionRollBackTogether() {
        service().requestCode(email);
        String code = sender.code.get();
        var transaction = new TransactionTemplate(app.getBean(PlatformTransactionManager.class));
        transaction.executeWithoutResult(
                status -> {
                    assertTrue(signIn().signInOrRegister(email, code).account().isPresent());
                    status.setRollbackOnly();
                });

        assertEquals(0, countAccountsFor(email));
        assertTrue(signIn().signInOrRegister(email, code).account().isPresent());
    }

    @Test
    void onlyAnExistingAdminCanGrantOrRemoveDeliveryPermission() {
        service().requestCode(email);
        var ordinary = signIn().signInOrRegister(email, sender.code.get()).account().orElseThrow();
        var roles = app.getBean(AccountRoleService.class);
        var accounts = app.getBean(UserAccountStore.class);
        assertThrows(
                SecurityException.class,
                () -> roles.setDeliveryRole(ordinary.id(), ordinary.id(), true));
        assertFalse(
                accounts.findById(ordinary.id()).orElseThrow().hasRole(UserRole.DELIVERY_AGENT));

        service().requestCode(adminEmail);
        var admin =
                signIn().signInOrRegister(adminEmail, sender.code.get()).account().orElseThrow();
        app.getBean(JdbcTemplate.class)
                .update(
                        "INSERT INTO market_user_role (user_id, role_name) VALUES (?, 'ADMIN')",
                        admin.id());

        roles.setDeliveryRole(admin.id(), ordinary.id(), true);
        roles.setDeliveryRole(admin.id(), ordinary.id(), true);
        var courier = accounts.findById(ordinary.id()).orElseThrow();
        assertTrue(courier.hasRole(UserRole.DELIVERY_AGENT));
        assertFalse(courier.hasRole(UserRole.ADMIN));
        assertThrows(
                SecurityException.class,
                () -> roles.setDeliveryRole(courier.id(), courier.id(), false));

        roles.setDeliveryRole(admin.id(), ordinary.id(), false);
        assertEquals(ordinary, accounts.findById(ordinary.id()).orElseThrow());
    }

    @Test
    void preservesWrongAttemptsAcrossRestartAndResendResetsThem() {
        service().requestCode(" " + email.toUpperCase(Locale.ROOT) + " ");
        String originalCode = sender.code.get();
        String wrongCode = "000000".equals(originalCode) ? "000001" : "000000";
        for (int attempt = 0; attempt < 4; attempt++) {
            assertEquals(Optional.of(WRONG_CODE), service().verify(email, wrongCode));
        }

        app.close();
        startApplication();
        assertEquals(Optional.of(ATTEMPTS_EXHAUSTED), service().verify(email, wrongCode));
        assertEquals(Optional.of(ATTEMPTS_EXHAUSTED), service().verify(email, originalCode));

        clock.advance(Duration.ofSeconds(60));
        service().requestCode(email);
        assertEquals(Optional.of(VERIFIED), service().verify(email, sender.code.get()));
        assertEquals(Optional.of(ALREADY_VERIFIED), service().verify(email, sender.code.get()));
    }

    @Test
    void checksResendAndExpiryBoundariesWithTheStoredTimestamp() {
        service().requestCode(email);
        clock.advance(Duration.ofMillis(59_999));
        assertThrows(IllegalStateException.class, () -> service().requestCode(email));
        assertEquals(1, sender.deliveries.get());

        clock.advance(Duration.ofMillis(1));
        service().requestCode(email);
        assertEquals(2, sender.deliveries.get());
        clock.advance(Duration.ofMinutes(5));
        assertEquals(Optional.of(EXPIRED), service().verify(email, sender.code.get()));
    }

    @Test
    void failedDeliveryLeavesNoCooldownOrVerifiableCode() {
        sender.beforeDelivery =
                () -> {
                    throw new DeliveryFailure();
                };
        assertThrows(DeliveryFailure.class, () -> service().requestCode(email));
        assertEquals(Optional.empty(), service().verify(email, "000000"));

        sender.beforeDelivery = () -> {};
        service().requestCode(email);
        assertEquals(1, sender.deliveries.get());
        assertEquals(Optional.of(VERIFIED), service().verify(email, sender.code.get()));
    }

    @Test
    void concurrentRequestsForSameEmailOnlyDeliverOnce() throws Exception {
        var enteredSender = new CountDownLatch(1);
        var releaseSender = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        sender.beforeDelivery =
                () -> {
                    enteredSender.countDown();
                    await(releaseSender);
                };
        var executor = Executors.newFixedThreadPool(2);
        try {
            final var first = executor.submit(() -> service().requestCode(email));
            assertTrue(enteredSender.await(5, SECONDS));
            var second =
                    executor.submit(
                            () -> {
                                secondStarted.countDown();
                                service().requestCode(email);
                            });
            assertTrue(secondStarted.await(5, SECONDS));
            assertThrows(TimeoutException.class, () -> second.get(200, MILLISECONDS));
            releaseSender.countDown();
            first.get(5, SECONDS);
            var rejected = assertThrows(ExecutionException.class, () -> second.get(5, SECONDS));
            assertInstanceOf(IllegalStateException.class, rejected.getCause());
            assertEquals(1, sender.deliveries.get());
        } finally {
            releaseSender.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, SECONDS));
        }
    }

    @Test
    void concurrentVerificationConsumesCodeOnlyOnce() throws Exception {
        service().requestCode(email);
        String code = sender.code.get();
        var start = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first =
                    executor.submit(
                            () -> {
                                start.await(5, SECONDS);
                                return service().verify(email, code).orElseThrow();
                            });
            var second =
                    executor.submit(
                            () -> {
                                start.await(5, SECONDS);
                                return service().verify(email, code).orElseThrow();
                            });
            assertEquals(
                    Set.of(VERIFIED, ALREADY_VERIFIED),
                    Set.copyOf(List.of(first.get(5, SECONDS), second.get(5, SECONDS))));
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, SECONDS));
        }
    }

    private EmailVerificationService service() {
        return app.getBean(EmailVerificationService.class);
    }

    private AccountSignInService signIn() {
        return app.getBean(AccountSignInService.class);
    }

    private int countAccountsFor(String email) {
        return app.getBean(JdbcTemplate.class)
                .queryForObject(
                        "SELECT COUNT(*) FROM market_user WHERE email = ?", Integer.class, email);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, SECONDS));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static final class DeliveryFailure extends RuntimeException {}

    private static final class RecordingSender implements EmailCodeSender {
        private final AtomicInteger deliveries = new AtomicInteger();
        private final AtomicReference<String> code = new AtomicReference<>();
        private Runnable beforeDelivery = () -> {};

        @Override
        public void send(String normalizedEmail, String sentCode) {
            beforeDelivery.run();
            code.set(sentCode);
            deliveries.incrementAndGet();
        }
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now =
                new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));

        @Override
        public Instant instant() {
            return now.get();
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return getZone().equals(zone) ? this : Clock.fixed(instant(), zone);
        }

        void advance(Duration duration) {
            now.updateAndGet(time -> time.plus(duration));
        }
    }
}
