package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceSyncRequestCheckpoint;
import wcwdfu.weasel.tradingjournal.service.TradingJournalExecution;

@Tag("medium")
class TradingJournalJobRepositoryIntegrationTest {

    private Flyway flyway;
    private JdbcTemplate jdbc;
    private TradingJournalRepository repository;
    private TradingJournalJobRepository blue;
    private TradingJournalJobRepository green;
    private long connectionId;
    private final Instant asOf = Instant.parse("2026-09-30T00:00:00Z");

    @BeforeEach
    void setup() {
        String schema = "journal_job_it_" + UUID.randomUUID().toString().replace("-", "");
        String url = required("TEST_DB_URL");
        flyway = Flyway.configure().dataSource(url, required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema).defaultSchema(schema).locations("classpath:db/migration").cleanDisabled(false).load();
        flyway.migrate();
        var source = new DriverManagerDataSource(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema,
            required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"));
        jdbc = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        var proxy = new ProxyFactory(new TradingJournalRepository(jdbc));
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        repository = (TradingJournalRepository) proxy.getProxy();
        blue = new TradingJournalJobRepository(jdbc, manager, Duration.ofSeconds(120), Duration.ofSeconds(20));
        green = new TradingJournalJobRepository(jdbc, manager, Duration.ofSeconds(120), Duration.ofSeconds(20));
        jdbc.update("""
            insert into user_account (id, google_sub, email, email_verified, nickname, name, status, role,
                last_login_at, created_at, updated_at)
            values (1, 'job-a', 'job-a@example.com', true, 'job-user', 'Job', 'ACTIVE', 'USER', now(), now(), now())
            """);
        connectionId = repository.upsertConnection(1, new byte[] {1}, new byte[] {2}, new byte[] {3},
            new byte[] {4}, "job-key", "job-alias");
    }

    @AfterEach
    void cleanup() {
        if (flyway != null) flyway.clean();
    }

    @Test
    void twoInstancesCannotClaimTheSameQueuedJob() throws Exception {
        UUID id = enqueue();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(() -> { ready.countDown(); start.await(); return blue.claimNext("blue"); });
            var second = threads.submit(() -> { ready.countDown(); start.await(); return green.claimNext("green"); });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var results = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertThat(results.stream().flatMap(java.util.Optional::stream).map(TradingJournalJobRepository.Claim::id))
                .containsExactly(id);
        } finally {
            start.countDown();
        }
    }

    @Test
    void forcedTerminationRecoversTheSameJobAndPagesAndFencesTheOldOwner() {
        UUID id = enqueue();
        var original = blue.claimNext("blue").orElseThrow();
        var execution = new TradingJournalExecution(blue);
        var checkpoints = new BinanceSyncRequestCheckpoint(jdbc, new ObjectMapper(), execution);
        AtomicInteger fetches = new AtomicInteger();
        execution.inJob(original, () -> checkpoints.inJob(id, () -> checkpoints.read("/fapi/v1/income",
            Map.of("page", "1"), () -> {
                fetches.incrementAndGet();
                return new ObjectMapper().readTree("[{\"tranId\":1,\"income\":\"2\"}]");
            })));
        jdbc.update("update trading_sync_job set execution_lease_until = now() - interval '1 second' where id = ?", id);
        var recovered = green.claimNext("green").orElseThrow();
        assertThat(recovered.id()).isEqualTo(id);
        assertThat(recovered.asOf()).isEqualTo(asOf);
        assertThat(recovered.token()).isNotEqualTo(original.token());
        assertThatThrownBy(() -> blue.withOwnership(original, () -> jdbc.update(
            "update trading_sync_job set imported_fill_count = 99 where id = ?", id)))
            .isInstanceOf(ExecutionStoppedException.class);
        blue.release(original);
        assertThat(jdbc.queryForObject("select execution_owner from trading_sync_job where id = ?", String.class, id))
            .isEqualTo("green");
        var nextExecution = new TradingJournalExecution(green);
        var nextPages = new BinanceSyncRequestCheckpoint(jdbc, new ObjectMapper(), nextExecution);
        nextExecution.inJob(recovered, () -> nextPages.inJob(id, () -> {
            var page = nextPages.read("/fapi/v1/income", Map.of("page", "1"), () -> {
                throw new AssertionError("The already saved page must not call Binance again.");
            });
            assertThat(page.get(0).path("tranId").asInt()).isEqualTo(1);
        }));
        assertThat(fetches).hasValue(1);
    }

    @Test
    void gracefulReturnMakesWorkImmediatelyAvailableWithoutWaitingForTheLease() {
        UUID id = enqueue();
        var original = blue.claimNext("blue").orElseThrow();
        assertThat(green.claimNext("green")).isEmpty();
        blue.release(original);
        assertThat(green.claimNext("green")).get().extracting(TradingJournalJobRepository.Claim::id).isEqualTo(id);
    }

    @Test
    void archiveWaitReturnsTheWorkerAndHonorsTheNextPollTime() {
        UUID id = enqueue();
        var original = blue.claimNext("blue").orElseThrow();
        blue.defer(original, Instant.now().plusSeconds(60));
        blue.release(original);
        assertThat(green.claimNext("green")).isEmpty();
        jdbc.update("update trading_sync_job set available_at = now() - interval '1 second' where id = ?", id);
        assertThat(green.claimNext("green")).get().extracting(TradingJournalJobRepository.Claim::id).isEqualTo(id);
    }

    @Test
    void rateLimitWaitKeepsTheFixedCollectionTimeAcrossInstances() {
        UUID id = enqueue();
        var original = blue.claimNext("blue").orElseThrow();
        blue.withOwnership(original, () -> {
            repository.waitForRateLimit(id, "BINANCE_RATE_LIMIT_WAIT", Instant.now().plusSeconds(60), asOf);
            return null;
        });
        blue.release(original);
        assertThat(green.claimNext("green")).isEmpty();
        jdbc.update("update trading_sync_job set rate_limit_retry_at = now() - interval '1 second' where id = ?", id);
        assertThat(green.claimNext("green")).get().satisfies(job -> {
            assertThat(job.id()).isEqualTo(id);
            assertThat(job.asOf()).isEqualTo(asOf);
        });
    }

    @Test
    void brokenWindowRegistrationRollsBackTheJobAsWell() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> repository.createQueuedJob(id, connectionId, "INITIAL", asOf, asOf, asOf,
            List.of(new DownloadWindow("INVALID", asOf, asOf)))).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(repository.findJob(connectionId, id)).isEmpty();
        assertThat(repository.findActiveJobId(connectionId)).isEmpty();
    }

    @Test
    void jobLockedForRebuildCannotBeReclaimedEvenAfterItsLeaseTimePasses() throws Exception {
        UUID id = enqueue();
        var original = blue.claimNext("blue").orElseThrow();
        var locked = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        jdbc.update("update trading_sync_job set execution_lease_until = clock_timestamp() + interval '1 second' where id = ?", id);
        try (var threads = Executors.newSingleThreadExecutor()) {
            var mutation = threads.submit(() -> blue.withOwnership(original, () -> {
                jdbc.update("update trading_sync_job set execution_lease_until = now() - interval '1 second' where id = ?", id);
                locked.countDown();
                try {
                    if (!finish.await(5, TimeUnit.SECONDS)) throw new AssertionError("Mutation timed out.");
                } catch (InterruptedException exception) {
                    throw new AssertionError(exception);
                }
                return null;
            }));
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(1100); // The committed lease expires while the mutation holds its row lock.
            assertThat(green.claimNext("green")).isEmpty();
            finish.countDown();
            mutation.get(10, TimeUnit.SECONDS);
            assertThat(green.claimNext("green")).isEmpty();
        } finally {
            finish.countDown();
        }
    }

    private UUID enqueue() {
        UUID id = UUID.randomUUID();
        repository.createQueuedJob(id, connectionId, "INITIAL", asOf.minusSeconds(1000), asOf, asOf,
            List.of(new DownloadWindow("TRADE", asOf.minusSeconds(1000), asOf)));
        return id;
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }
}
