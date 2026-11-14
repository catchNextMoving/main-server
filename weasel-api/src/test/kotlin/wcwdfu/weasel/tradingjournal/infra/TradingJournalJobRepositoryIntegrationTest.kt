package wcwdfu.weasel.tradingjournal.infra

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.assertj.core.api.ThrowingConsumer
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.aop.framework.ProxyFactory
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource
import org.springframework.transaction.interceptor.TransactionInterceptor
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.SyncJobRecord
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceSyncRequestCheckpoint
import wcwdfu.weasel.tradingjournal.service.TradingJournalExecution
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Supplier

@Tag("medium")
class TradingJournalJobRepositoryIntegrationTest {
    private var flyway: Flyway? = null
    private var jdbc: JdbcTemplate? = null
    private var repository: TradingJournalRepository? = null
    private var blue: TradingJournalJobRepository? = null
    private var green: TradingJournalJobRepository? = null
    private var connectionId: Long = 0
    private val asOf: Instant = Instant.parse("2026-09-30T00:00:00Z")

    @BeforeEach
    fun setup() {
        val schema = "journal_job_it_" + UUID.randomUUID().toString().replace("-", "")
        val url = required("TEST_DB_URL")
        flyway = Flyway.configure().dataSource(url, required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema).defaultSchema(schema).locations("classpath:db/migration").cleanDisabled(false).load()
        flyway!!.migrate()
        val source = DriverManagerDataSource(
            url + (if (url.contains("?")) "&" else "?") + "currentSchema=" + schema,
            required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        )
        jdbc = JdbcTemplate(source)
        val manager = DataSourceTransactionManager(source)
        val proxy = ProxyFactory(TradingJournalRepository(jdbc!!))
        proxy.addAdvice(TransactionInterceptor(manager, AnnotationTransactionAttributeSource()))
        repository = proxy.getProxy() as TradingJournalRepository
        blue = TradingJournalJobRepository(jdbc!!, manager, Duration.ofSeconds(120), Duration.ofSeconds(20))
        green = TradingJournalJobRepository(jdbc!!, manager, Duration.ofSeconds(120), Duration.ofSeconds(20))
        jdbc!!.update(
            """insert into user_account (id, google_sub, email, email_verified, nickname, name, status, role,
    last_login_at, created_at, updated_at)
values (1, 'job-a', 'job-a@example.com', true, 'job-user', 'Job', 'ACTIVE', 'USER', now(), now(), now())"""
        )
        connectionId = repository!!.upsertConnection(
            1, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3),
            byteArrayOf(4), "job-key", "job-alias"
        )
    }

    @AfterEach
    fun cleanup() { if (flyway != null) flyway!!.clean() }

    @Test
    @kotlin.Throws(Exception::class)
    fun twoInstancesCannotClaimTheSameQueuedJob() {
        val id = enqueue()
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        try {
            Executors.newFixedThreadPool(2).use { threads ->
                val first: Future<Optional<Claim>?> = threads.submit<Optional<Claim>?>(Callable {
                    ready.countDown()
                    start.await()
                    blue!!.claimNext("blue")
                })
                val second: Future<Optional<Claim>?> = threads.submit<Optional<Claim>?>(Callable {
                    ready.countDown()
                    start.await()
                    green!!.claimNext("green")
                })
                Assertions.assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue()
                start.countDown()
                val results =
                    java.util.List.of<Optional<Claim>?>(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))
                Assertions.assertThat<UUID?>(results.stream().flatMap<Claim> { it.stream() }
                    .map<UUID>(Claim::id))
                    .containsExactly(id)
            }
        } finally {
            start.countDown()
        }
    }

    @Test
    fun forcedTerminationRecoversTheSameJobAndPagesAndFencesTheOldOwner() {
        val id = enqueue()
        val original = blue!!.claimNext("blue")!!.orElseThrow()
        val execution = TradingJournalExecution(blue!!)
        val checkpoints = BinanceSyncRequestCheckpoint(jdbc!!, ObjectMapper(), execution)
        val fetches = AtomicInteger()
        execution.inJob(original, Runnable {
            checkpoints.inJob(id, Runnable {
                checkpoints.read(
                    "/fapi/v1/income",
                    java.util.Map.of<String, String>("page", "1"), Supplier {
                        fetches.incrementAndGet()
                        ObjectMapper().readTree("[{\"tranId\":1,\"income\":\"2\"}]")
                    })
            })
        })
        jdbc!!.update(
            "update trading_sync_job set execution_lease_until = now() - interval '1 second' where id = ?",
            id
        )
        val recovered = green!!.claimNext("green")!!.orElseThrow()
        Assertions.assertThat<UUID?>(recovered.id).isEqualTo(id)
        Assertions.assertThat(recovered.asOf).isEqualTo(asOf)
        Assertions.assertThat<UUID?>(recovered.token).isNotEqualTo(original.token)
        Assertions.assertThatThrownBy(ThrowingCallable {
            blue!!.withOwnership<Int?>(original, Supplier {
                jdbc!!.update(
                    "update trading_sync_job set imported_fill_count = 99 where id = ?", id
                )
            })
        })
            .isInstanceOf(ExecutionStoppedException::class.java)
        blue!!.release(original)
        Assertions.assertThat(
            jdbc!!.queryForObject<String>(
                "select execution_owner from trading_sync_job where id = ?",
                String::class.java,
                id
            )
        )
            .isEqualTo("green")
        val nextExecution = TradingJournalExecution(green!!)
        val nextPages = BinanceSyncRequestCheckpoint(jdbc!!, ObjectMapper(), nextExecution)
        nextExecution.inJob(recovered, Runnable {
            nextPages.inJob(id, Runnable {
                val page = nextPages.read("/fapi/v1/income", java.util.Map.of<String, String>("page", "1"), Supplier {
                    throw AssertionError("The already saved page must not call Binance again.")
                })
                Assertions.assertThat(page!!.get(0).path("tranId").asInt()).isEqualTo(1)
            })
        })
        Assertions.assertThat(fetches).hasValue(1)
    }

    @Test
    fun gracefulReturnMakesWorkImmediatelyAvailableWithoutWaitingForTheLease() {
        val id = enqueue()
        val original = blue!!.claimNext("blue")!!.orElseThrow()
        Assertions.assertThat<Claim?>(green!!.claimNext("green")).isEmpty()
        blue!!.release(original)
        Assertions.assertThat<Claim?>(green!!.claimNext("green")).get().extracting<UUID?>(Claim::id).isEqualTo(id)
    }

    @Test
    fun archiveWaitReturnsTheWorkerAndHonorsTheNextPollTime() {
        val id = enqueue()
        val original = blue!!.claimNext("blue")!!.orElseThrow()
        blue!!.defer(original, Instant.now().plusSeconds(60))
        blue!!.release(original)
        Assertions.assertThat<Claim?>(green!!.claimNext("green")).isEmpty()
        jdbc!!.update("update trading_sync_job set available_at = now() - interval '1 second' where id = ?", id)
        Assertions.assertThat<Claim?>(green!!.claimNext("green")).get().extracting<UUID?>(Claim::id).isEqualTo(id)
    }

    @Test
    fun rateLimitWaitKeepsTheFixedCollectionTimeAcrossInstances() {
        val id = enqueue()
        val original = blue!!.claimNext("blue")!!.orElseThrow()
        blue!!.withOwnership<Any?>(original, Supplier {
            repository!!.waitForRateLimit(id, "BINANCE_RATE_LIMIT_WAIT", Instant.now().plusSeconds(60), asOf)
            null
        })
        blue!!.release(original)
        Assertions.assertThat<Claim?>(green!!.claimNext("green")).isEmpty()
        jdbc!!.update("update trading_sync_job set rate_limit_retry_at = now() - interval '1 second' where id = ?", id)
        Assertions.assertThat<Claim?>(green!!.claimNext("green")).get().satisfies(ThrowingConsumer { job: Claim ->
            Assertions.assertThat<UUID?>(job.id).isEqualTo(id)
            Assertions.assertThat(job.asOf).isEqualTo(asOf)
        })
    }

    @Test
    fun brokenWindowRegistrationRollsBackTheJobAsWell() {
        val id = UUID.randomUUID()
        Assertions.assertThatThrownBy(ThrowingCallable {
            repository!!.createQueuedJob(
                id, connectionId, "INITIAL", asOf, asOf, asOf,
                java.util.List.of<DownloadWindow>(DownloadWindow("INVALID", asOf, asOf))
            )
        }).isInstanceOf(DataAccessException::class.java)
        Assertions.assertThat<SyncJobRecord?>(repository!!.findJob(connectionId, id)).isEmpty()
        Assertions.assertThat<UUID?>(repository!!.findActiveJobId(connectionId)).isEmpty()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun jobLockedForRebuildCannotBeReclaimedEvenAfterItsLeaseTimePasses() {
        val id = enqueue()
        val original = blue!!.claimNext("blue")!!.orElseThrow()
        val locked = CountDownLatch(1)
        val finish = CountDownLatch(1)
        jdbc!!.update(
            "update trading_sync_job set execution_lease_until = clock_timestamp() + interval '1 second' where id = ?",
            id
        )
        try {
            Executors.newSingleThreadExecutor().use { threads ->
                val mutation: Future<Any?> = threads.submit<Any?>(Callable {
                    blue!!.withOwnership<Any?>(original, Supplier {
                        jdbc!!.update(
                            "update trading_sync_job set execution_lease_until = now() - interval '1 second' where id = ?",
                            id
                        )
                        locked.countDown()
                        try { if (!finish.await(5, TimeUnit.SECONDS)) throw AssertionError("Mutation timed out.") } catch (exception: InterruptedException) {
                            throw AssertionError(exception)
                        }
                        null
                    })
                })
                Assertions.assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue()
                Thread.sleep(1100) // The committed lease expires while the mutation holds its row lock.
                Assertions.assertThat<Claim?>(green!!.claimNext("green")).isEmpty()
                finish.countDown()
                mutation.get(10, TimeUnit.SECONDS)
                Assertions.assertThat<Claim?>(green!!.claimNext("green")).isEmpty()
            }
        } finally {
            finish.countDown()
        }
    }

    private fun enqueue(): UUID {
        val id = UUID.randomUUID()
        repository!!.createQueuedJob(
            id, connectionId, "INITIAL", asOf.minusSeconds(1000), asOf, asOf,
            java.util.List.of<DownloadWindow>(DownloadWindow("TRADE", asOf.minusSeconds(1000), asOf))
        )
        return id
    }

    private fun required(name: String?): String {
        val value = System.getenv(name)
        check(!(value == null || value.isBlank())) { name + " is required." }
        return value
    }
}
