package wcwdfu.weasel.tradingjournal.infra

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.assertj.core.api.ThrowingConsumer
import org.assertj.core.api.iterable.ThrowingExtractor
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import com.zaxxer.hikari.HikariDataSource
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionCallback
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.EpisodeState
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft
import wcwdfu.weasel.tradingjournal.domain.TradingJournalFillRetentionPolicy
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.*
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService
import wcwdfu.weasel.tradingjournal.service.TradingJournalRetentionService
import java.math.BigDecimal
import java.sql.Connection
import java.sql.DriverManager
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.*
import java.util.concurrent.*
import java.util.function.Consumer
import java.util.function.IntPredicate
import java.util.function.Predicate
import java.util.stream.IntStream

@Tag("medium")
class TradingJournalRetentionIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun archiveQuotaIsPerConnectionKindAndUtcMonth() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val september = Instant.parse("2026-09-30T23:00:00Z")
            for (index in 0..4) {
                Assertions.assertThat(repository.reserveArchiveRequest(connectionId, "TRADE", september)).isTrue()
            }
            Assertions.assertThat(repository.reserveArchiveRequest(connectionId, "TRADE", september)).isFalse()
            Assertions.assertThat(repository.reserveArchiveRequest(connectionId, "INCOME", september)).isTrue()
            Assertions.assertThat(
                repository.reserveArchiveRequest(
                    connectionId, "TRADE",
                    Instant.parse("2026-10-01T00:00:00Z")
                )
            ).isTrue()
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun resumedDownloadWindowsStartWithTheNewestRange() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val jobId = UUID.randomUUID()
            val oldest = Instant.parse("2020-09-21T00:00:00Z")
            val newest = Instant.parse("2026-09-21T00:00:00Z")
            repository.createJob(jobId, connectionId, "INITIAL", oldest, newest)
            repository.createDownloadWindows(
                jobId, java.util.List.of<DownloadWindow>(
                    DownloadWindow("TRADE", oldest, Instant.parse("2021-09-20T23:59:59.999Z")),
                    DownloadWindow("TRADE", Instant.parse("2025-09-21T00:00:00Z"), newest)
                )
            )
            Assertions.assertThat<DownloadWindowRecord?>(repository.findDownloadWindows(jobId))
                .extracting<Instant?, RuntimeException?>(ThrowingExtractor { window: DownloadWindowRecord -> window.from })
                .containsExactly(Instant.parse("2025-09-21T00:00:00Z"), oldest)
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun partialRunFinishesAndOnlyPendingWindowsBecomeSeparateHistoryWork() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val jobId = UUID.randomUUID()
            val from = Instant.parse("2021-09-21T00:00:00Z")
            val to = Instant.parse("2026-09-21T00:00:00Z")
            repository.createJob(jobId, connectionId, "INITIAL", Instant.parse("2020-09-21T00:00:00Z"), to)
            val oldest = Instant.parse("2020-09-21T00:00:00Z")
            repository.createDownloadWindows(
                jobId, java.util.List.of<DownloadWindow>(
                    DownloadWindow("TRADE", from, to),
                    DownloadWindow("TRADE", oldest, from.minusMillis(1)),
                    DownloadWindow("INCOME", oldest, from.minusMillis(1))
                )
            )
            repository.updateDownload(jobId, "TRADE", from, "done", "IMPORTED")
            repository.updateDownload(jobId, "INCOME", oldest, "already-requested", "POLLING")
            jdbc!!.update("update trading_sync_job set status = 'RUNNING' where id = ?", jobId)

            val retryAt = Instant.parse("2026-10-01T00:00:00Z")
            val historyId = repository.completePartiallyAndDeferHistory(jobId, connectionId, from, to, retryAt)

            Assertions.assertThat<SyncJobRecord?>(repository.findJob(connectionId, jobId).orElseThrow()).satisfies(
                ThrowingConsumer { job: SyncJobRecord ->
                    Assertions.assertThat(job.status).isEqualTo("PARTIALLY_COMPLETED")
                    Assertions.assertThat(job.completedAt).isNotNull()
                })
            Assertions.assertThat<UUID?>(repository.findWaitingFullJobId(connectionId)).contains(historyId)
            Assertions.assertThat<UUID?>(repository.findLastForegroundJobId(connectionId)).contains(jobId)
            Assertions.assertThat<HistoryBackfillRecord?>(repository.findHistoryBackfill(connectionId).orElseThrow())
                .satisfies(
                    ThrowingConsumer { history: HistoryBackfillRecord ->
                        Assertions.assertThat(history.remainingWindows).isEqualTo(2)
                        Assertions.assertThat(history.retryAt).isEqualTo(retryAt)
                    })
            Assertions.assertThat<DownloadWindowRecord?>(repository.findDownloadWindows(historyId)).hasSize(2)
                .anySatisfy(
                    ThrowingConsumer { window: DownloadWindowRecord ->
                        Assertions.assertThat(window.downloadId).isEqualTo("already-requested")
                        Assertions.assertThat(window.status).isEqualTo("POLLING")
                    })
            Assertions.assertThat<UUID?>(
                repository.completePartiallyAndDeferHistory(
                    jobId,
                    connectionId,
                    from,
                    to,
                    retryAt
                )
            )
                .isEqualTo(historyId)
            Assertions.assertThat<ConnectionCoverageRecord?>(repository.findConnectionCoverage(connectionId))
                .satisfies(
                    ThrowingConsumer { coverage: ConnectionCoverageRecord ->
                        Assertions.assertThat(coverage.coverageFrom).isEqualTo(from)
                        Assertions.assertThat(coverage.coverageTo).isEqualTo(to)
                        Assertions.assertThat(coverage.historyYears).isNull()
                    })
            Assertions.assertThat(repository.findConnectionById(connectionId).orElseThrow().lastSyncedAt)
                .isEqualTo(to)
            Assertions.assertThat(repository.claimHistoryJob(historyId, connectionId, retryAt.minusSeconds(1), false))
                .isFalse()
            val recentId = UUID.randomUUID()
            repository.createJob(recentId, connectionId, "INCREMENTAL", to, to.plusSeconds(60))
            Assertions.assertThat(repository.claimHistoryJob(historyId, connectionId, retryAt, false)).isFalse()
            repository.completeJob(recentId, connectionId, "PAID", 6, from, to.plusSeconds(60))
            Assertions.assertThat(repository.claimHistoryJob(historyId, connectionId, retryAt, false)).isTrue()
            Assertions.assertThat(repository.claimHistoryJob(historyId, connectionId, retryAt, false)).isFalse()
            repository.completeJob(historyId, connectionId, "PAID", 6, oldest, to)
            Assertions.assertThat<HistoryBackfillRecord?>(repository.findHistoryBackfill(connectionId)).isEmpty()
            Assertions.assertThat(repository.findConnectionById(connectionId).orElseThrow().lastSyncedAt)
                .isEqualTo(to.plusSeconds(60))
            Assertions.assertThat(repository.findJob(connectionId, jobId).orElseThrow().status)
                .isEqualTo("PARTIALLY_COMPLETED")
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun concurrentApiInstancesClaimOnlyOneMonthlyHistoryWorker() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val now = Instant.now()
            val sourceId = UUID.randomUUID()
            repository.createJob(sourceId, connectionId, "INITIAL", now.minusSeconds(1000), now)
            repository.createDownloadWindows(
                sourceId, java.util.List.of<DownloadWindow>(
                    DownloadWindow("TRADE", now.minusSeconds(1000), now)
                )
            )
            val transaction = TransactionTemplate(DataSourceTransactionManager(jdbc!!.getDataSource()!!))
            val historyId = transaction.execute<UUID?>(TransactionCallback { status: TransactionStatus ->
                repository.completePartiallyAndDeferHistory(
                    sourceId, connectionId, null, now, now.minusSeconds(1)
                )
            })
            val jobs = TradingJournalJobRepository(
                jdbc,
                DataSourceTransactionManager(jdbc.getDataSource()!!),
                Duration.ofSeconds(120), Duration.ofSeconds(20)
            )
            val ready = CountDownLatch(2)
            val start = CountDownLatch(1)
            try {
                Executors.newFixedThreadPool(2).use { workers ->
                    val claim = Callable {
                        ready.countDown()
                        start.await()
                        jobs.claimNext(UUID.randomUUID().toString())!!.isPresent()
                    }
                    val first: Future<Boolean?> = workers.submit<Boolean?>(claim)
                    val second: Future<Boolean?> = workers.submit<Boolean?>(claim)
                    Assertions.assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue()
                    start.countDown()
                    Assertions.assertThat<Boolean?>(
                        java.util.List.of<Boolean>(
                            first.get(10, TimeUnit.SECONDS),
                            second.get(10, TimeUnit.SECONDS)
                        )
                    ).containsExactlyInAnyOrder(true, false)
                }
            } finally {
                start.countDown()
            }
            Assertions.assertThat<UUID?>(repository.findActiveJobId(connectionId)).contains(historyId)
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun migrationPreservesExistingQuotaWaitAndCreatesSeparateHistoryWithoutResettingUsage() {
        withSchema("49", Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val from = Instant.parse("2020-09-21T00:00:00Z")
            val to = Instant.parse("2026-09-21T00:00:00Z")
            val sourceId = UUID.randomUUID()
            repository.createJob(sourceId, connectionId, "INITIAL", from, to)
            repository.createDownloadWindows(
                sourceId, java.util.List.of<DownloadWindow>(
                    DownloadWindow("TRADE", from, from.plusSeconds(1000)),
                    DownloadWindow("INCOME", from, from.plusSeconds(1000))
                )
            )
            repository.updateDownload(sourceId, "INCOME", from, "stored-download", "IMPORTED")
            jdbc!!.update("update trading_sync_job set status = 'WAITING_QUOTA' where id = ?", sourceId)
            repository.reserveArchiveRequest(connectionId, "TRADE", to)
            val schema = jdbc.queryForObject<String>("select current_schema()", String::class.java)
            Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration").load().migrate()

            Assertions.assertThat(repository.findJob(connectionId, sourceId).orElseThrow().status)
                .isEqualTo("PARTIALLY_COMPLETED")
            val history = repository.findHistoryBackfill(connectionId).orElseThrow()
            Assertions.assertThat<UUID?>(history.id).isNotEqualTo(sourceId)
            Assertions.assertThat(history.remainingWindows).isEqualTo(1)
            Assertions.assertThat(history.retryAt).isNotNull()
            Assertions.assertThat<DownloadWindowRecord?>(repository.findDownloadWindows(sourceId)).hasSize(2)
            Assertions.assertThat<DownloadWindowRecord?>(repository.findDownloadWindows(history.id)).hasSize(1)
            Assertions.assertThat<DownloadWindowRecord?>(repository.findCoverageDownloadWindows(history.id))
                .hasSize(2)
                .anySatisfy(ThrowingConsumer { window: DownloadWindowRecord ->
                    Assertions.assertThat(window.status).isEqualTo("IMPORTED")
                })
            Assertions.assertThat(
                jdbc.queryForObject<Int>(
                    "select count(*) from trading_archive_request_usage",
                    Int::class.java
                )
            ).isEqualTo(1)
            Assertions.assertThat<UUID?>(repository.findActiveJobId(connectionId)).isEmpty()
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun combinedLedgerAndWalletCapsAreExactAndUserScoped() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionA = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val connectionB = repository.upsertConnection(
                2L, byteArrayOf(5), byteArrayOf(6), byteArrayOf(7), byteArrayOf(8), "b", "alias-b"
            )
            val cutoff = Instant.parse("2025-09-21T00:00:00Z")
            jdbc!!.update(
                """insert into trading_ledger_event (
    connection_id, exchange_transaction_id, event_type, income_type, asset,
    amount, occurred_at_epoch_ms, occurred_at, created_at
)
select ?, value, 'OTHER', 'TEST', 'USDT', 1, value,
       timestamptz '2026-01-01T00:00:00Z' + value * interval '1 millisecond', now()
from generate_series(1, 50001) value""", connectionA
            )
            jdbc.update(
                """insert into trading_wallet_transaction (
    connection_id, direction, exchange_record_id, asset, amount, withdrawal_fee,
    network, status_original, status_normalized, tx_id, occurred_at, completed_at,
    created_at, updated_at
)
select ?, 'DEPOSIT', 'wallet-' || value, 'USDT', 1, null,
       'ETH', '1', 'COMPLETED', 'tx-' || value,
       timestamptz '2026-02-01T00:00:00Z' + value * interval '1 millisecond', null,
       now(), now()
from generate_series(1, 50000) value""", connectionA
            )
            jdbc.update(
                """insert into trading_wallet_transaction (
    connection_id, direction, exchange_record_id, asset, amount, status_original,
    status_normalized, occurred_at, created_at, updated_at
) values (?, 'DEPOSIT', 'old', 'USDT', 1, '1', 'COMPLETED',
          timestamptz '2025-01-01T00:00:00Z', now(), now()),
         (?, 'DEPOSIT', 'other-user', 'USDT', 1, '1', 'COMPLETED',
          timestamptz '2026-01-01T00:00:00Z', now(), now())""", connectionA, connectionB
            )

            val dataSource = requireNotNull(jdbc.dataSource)
            val transactions = TransactionTemplate(DataSourceTransactionManager(dataSource))
            transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                repository.pruneFinancialEvents(
                    connectionA,
                    cutoff,
                    100000
                )
            }
            )
            Assertions.assertThat(financialCount(jdbc, connectionA)).isEqualTo(100000)
            Assertions.assertThat(walletCount(jdbc, connectionB)).isOne()
            Assertions.assertThat(
                jdbc.queryForObject<Int>(
                    """select count(*) from trading_wallet_transaction
where connection_id = ? and exchange_record_id = 'old'""", Int::class.java, connectionA
                )
            ).isZero()

            transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                repository.pruneFinancialEvents(
                    connectionA,
                    cutoff,
                    15000
                )
            }
            )
            Assertions.assertThat(financialCount(jdbc, connectionA)).isEqualTo(15000)
            Assertions.assertThat(walletCount(jdbc, connectionB)).isOne()

            val columns = jdbc.queryForList<String>(
                """select column_name from information_schema.columns
where table_schema = current_schema() and table_name = 'trading_wallet_transaction'""", String::class.java
            )
            Assertions.assertThat<String?>(columns).doesNotContain("address", "address_tag")
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun fillPruneAndEpisodeRebuildRollBackTogetherThenKeepWholeRecentEpisodes() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            saveRoundTrip(repository, connectionId, 10L, Instant.parse("2026-01-01T00:00:00Z"))
            saveRoundTrip(repository, connectionId, 20L, Instant.parse("2026-02-01T00:00:00Z"))
            saveRoundTrip(repository, connectionId, 30L, Instant.parse("2026-03-01T00:00:00Z"))
            val reconstructor = PositionEpisodeReconstructor()
            repository.replaceEpisodes(
                connectionId,
                reconstructor.reconstruct(repository.findAllFills(connectionId)),
                java.util.Map.of<Int, BigDecimal>()
            )
            Assertions.assertThat(fillCount(jdbc!!, connectionId)).isEqualTo(6)
            Assertions.assertThat(episodeCount(jdbc, connectionId)).isEqualTo(3)

            val dataSource = requireNotNull(jdbc.dataSource)
            val transactions = TransactionTemplate(DataSourceTransactionManager(dataSource))
            val failing: TradingJournalRepository = object : TradingJournalRepository(jdbc) {
                override fun replaceEpisodes(
                    ignoredConnectionId: Long,
                    ignoredEpisodes: MutableList<EpisodeDraft>,
                    ignoredFunding: MutableMap<Int, BigDecimal>
                ) { throw IllegalStateException("forced rebuild failure") }
            }
            val policy = JournalPolicy(JournalTier.FREE, 1, 4, 15000)
            val failingService = retentionService(failing, reconstructor)

            Assertions.assertThatThrownBy(ThrowingCallable {
                transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                    failingService.applyAndRebuild(
                        connectionId,
                        policy,
                        Instant.parse("2026-09-21T00:00:00Z")
                    )
                }
                )
            }).isInstanceOf(IllegalStateException::class.java)
            Assertions.assertThat(fillCount(jdbc, connectionId)).isEqualTo(6)
            Assertions.assertThat(episodeCount(jdbc, connectionId)).isEqualTo(3)

            val service = retentionService(repository, reconstructor)
            transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                service.applyAndRebuild(
                    connectionId,
                    policy,
                    Instant.parse("2026-09-21T00:00:00Z")
                )
            }
            )
            Assertions.assertThat(fillCount(jdbc, connectionId)).isEqualTo(4)
            Assertions.assertThat(episodeCount(jdbc, connectionId)).isEqualTo(2)
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun importantEpisodeAndItsFundingSurviveDateAndFillCapsWithoutConsumingOrdinaryCaps() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val importantOpenedAt = Instant.parse("2024-01-01T00:00:00Z")
            repository.saveFills(
                connectionId, java.util.List.of<ImportedFill>(
                    hedgeFill(10L, "BUY", "LONG", BigDecimal.ZERO, importantOpenedAt),
                    hedgeFill(11L, "SELL", "LONG", BigDecimal.ONE, importantOpenedAt.plusSeconds(60)),
                    hedgeFill(12L, "SELL", "SHORT", BigDecimal.ZERO, importantOpenedAt),
                    hedgeFill(13L, "BUY", "SHORT", BigDecimal.ONE, importantOpenedAt.plusSeconds(60))
                )
            )
            saveRoundTrip(repository, connectionId, 20L, Instant.parse("2026-02-01T00:00:00Z"))
            saveRoundTrip(repository, connectionId, 30L, Instant.parse("2026-03-01T00:00:00Z"))
            val reconstructor = PositionEpisodeReconstructor()
            repository.replaceEpisodes(
                connectionId,
                reconstructor.reconstruct(repository.findAllFills(connectionId)),
                java.util.Map.of<Int, BigDecimal>()
            )
            val importantEpisodeId: Long = jdbc!!.queryForObject<Long>(
                """select id from trading_position_episode
where connection_id = ? and opened_at = ? and direction = 'LONG'""", Long::class.java, connectionId, java.sql.Timestamp.from(importantOpenedAt)
            )!!
            repository.updateMemo(connectionId, importantEpisodeId, "keep all user state")
            repository.updateEpisodeState(connectionId, importantEpisodeId, true, true)
            jdbc.update(
                """insert into trading_ledger_event (
    connection_id, exchange_transaction_id, event_type, income_type, asset, symbol,
    amount, occurred_at_epoch_ms, occurred_at, created_at
) values
    (?, 101, 'FUNDING_FEE', 'FUNDING_FEE', 'USDT', 'BTCUSDT', -0.25, ?, ?, now()),
    (?, 102, 'OTHER', 'TEST', 'USDT', null, 1, ?, ?, now()),
    (?, 103, 'OTHER', 'TEST', 'USDT', null, 1, ?, ?, now())""",
                connectionId, importantOpenedAt.plusSeconds(30).toEpochMilli(),
                Timestamp.from(importantOpenedAt.plusSeconds(30)),
                connectionId, Instant.parse("2026-02-01T00:00:00Z").toEpochMilli(),
                Timestamp.from(Instant.parse("2026-02-01T00:00:00Z")),
                connectionId, Instant.parse("2026-03-01T00:00:00Z").toEpochMilli(),
                Timestamp.from(Instant.parse("2026-03-01T00:00:00Z"))
            )

            val dataSource = requireNotNull(jdbc.dataSource)
            val transactions = TransactionTemplate(DataSourceTransactionManager(dataSource))
            val policy = JournalPolicy(JournalTier.FREE, 1, 2, 1)
            val service = retentionService(repository, reconstructor)
            transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                service.applyAndRebuild(
                    connectionId,
                    policy,
                    Instant.parse("2026-09-21T00:00:00Z")
                )
            }
            )

            Assertions.assertThat(fillCount(jdbc, connectionId)).isEqualTo(6)
            Assertions.assertThat(episodeCount(jdbc, connectionId)).isEqualTo(3)
            Assertions.assertThat<EpisodeRecord?>(repository.findEpisode(connectionId, importantEpisodeId)).get()
                .satisfies(
                    ThrowingConsumer { episode: EpisodeRecord ->
                        Assertions.assertThat(episode.memo).isEqualTo("keep all user state")
                        Assertions.assertThat(episode.important).isTrue()
                        Assertions.assertThat(episode.hidden).isTrue()
                        Assertions.assertThat(episode.fundingFee).isEqualByComparingTo("-0.125")
                        Assertions.assertThat(episode.netPnl).isEqualByComparingTo("0.875")
                    })
            Assertions.assertThat(
                jdbc.queryForObject<Int>(
                    "select count(*) from trading_ledger_event where connection_id = ?",
                    Int::class.java,
                    connectionId
                )
            ).isEqualTo(2)
            Assertions.assertThat(
                jdbc.queryForObject<Int>(
                    """select count(*) from trading_ledger_event
where connection_id = ? and exchange_transaction_id = 101""", Int::class.java, connectionId
                )
            ).isOne()
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun freeAdminAndPaidImportantEpisodeTransitionsAreUnlimited() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val openedAt = Instant.parse("2026-01-01T00:00:00Z")
            for (index in 0..101) {
                saveRoundTrip(repository, connectionId, 1000L + index * 2L, openedAt.plusSeconds(index * 120L))
            }
            val reconstructor = PositionEpisodeReconstructor()
            repository.replaceEpisodes(
                connectionId,
                reconstructor.reconstruct(repository.findAllFills(connectionId)),
                java.util.Map.of<Int, BigDecimal>()
            )
            val episodeIds: MutableList<Long> = jdbc!!.queryForList<Long>(
                """select id from trading_position_episode where connection_id = ? order by opened_at""", Long::class.java, connectionId
            ).map { requireNotNull(it) }.toMutableList()
            for (index in 0..98) repository.updateEpisodeState(connectionId, episodeIds.get(index), true, null)

            val dataSource = requireNotNull(jdbc.dataSource)
            val transactionManager = DataSourceTransactionManager(dataSource)
            val policyService = TradingJournalPolicyService(
                repository, Clock.fixed(Instant.parse("2026-09-21T00:00:00Z"), ZoneOffset.UTC)
            )
            val query = TradingJournalQueryService(
                repository, ObjectMapper(),
                PositionEpisodeActionAggregator(), policyService,
                Clock.fixed(Instant.parse("2026-09-21T00:00:00Z"), ZoneOffset.UTC)
            )
            val ready = CountDownLatch(2)
            val start = CountDownLatch(1)
            Executors.newFixedThreadPool(2).use { executor ->
                val first: Future<Any?> = executor.submit<Any?>(Callable {
                    updateImportant(
                        transactionManager, query, episodeIds.get(99), ready, start
                    )
                })
                val second: Future<Any?> = executor.submit<Any?>(Callable {
                    updateImportant(
                        transactionManager, query, episodeIds.get(100), ready, start
                    )
                })
                ready.await()
                start.countDown()
                val results = java.util.List.of<Any>(first.get(), second.get())
                Assertions.assertThat<Any?>(results).allMatch(Predicate { result: Any -> result !is RuntimeException })
            }
            Assertions.assertThat(repository.countImportantEpisodes(connectionId)).isEqualTo(101)

            jdbc.update("update user_account set role = 'ADMIN' where id = 1")
            val transactions = TransactionTemplate(transactionManager)
            transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                query.updateEpisodeState(
                    1L,
                    episodeIds.get(99),
                    true,
                    null
                )
            }
            )
            transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                query.updateEpisodeState(
                    1L,
                    episodeIds.get(100),
                    true,
                    null
                )
            }
            )
            Assertions.assertThat(repository.countImportantEpisodes(connectionId)).isEqualTo(101)

            jdbc.update("update user_account set role = 'USER' where id = 1")
            jdbc.update(
                """insert into trading_journal_entitlement (
    user_account_id, tier, valid_from, valid_until, source,
    updated_by_user_account_id, created_at, updated_at
) values (1, 'PAID', timestamptz '2026-01-01T00:00:00Z', null, 'TEST', 1, now(), now())"""
            )
            transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                query.updateEpisodeState(
                    1L,
                    episodeIds.get(101),
                    true,
                    null
                )
            }
            )
            Assertions.assertThat(repository.countImportantEpisodes(connectionId)).isEqualTo(102)
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun retentionWaitsForPreferenceUpdateAndPreservesTheNewImportantState() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val openedAt = Instant.parse("2024-01-01T00:00:00Z")
            saveRoundTrip(repository, connectionId, 10L, openedAt)
            val reconstructor = PositionEpisodeReconstructor()
            repository.replaceEpisodes(
                connectionId,
                reconstructor.reconstruct(repository.findAllFills(connectionId)),
                java.util.Map.of<Int, BigDecimal>()
            )
            val episodeId: Long = jdbc!!.queryForObject<Long>(
                "select id from trading_position_episode where connection_id = ?",
                Long::class.java,
                connectionId
            )!!
            val dataSource = requireNotNull(jdbc.dataSource)
            val transactionManager = DataSourceTransactionManager(dataSource)
            val service = retentionService(repository, reconstructor)
            val policy = JournalPolicy(JournalTier.FREE, 1, 10000, 15000)
            val stateUpdated = CountDownLatch(1)
            val allowCommit = CountDownLatch(1)
            Executors.newFixedThreadPool(2).use { executor ->
                val preference: Future<*> = executor.submit(Runnable {
                    TransactionTemplate(transactionManager)
                        .executeWithoutResult(Consumer { ignored: TransactionStatus ->
                            repository.lockUserAccount(1L)
                            repository.lockConnection(connectionId)
                            repository.updateEpisodeState(connectionId, episodeId, true, true)
                            stateUpdated.countDown()
                            try { allowCommit.await() } catch (exception: InterruptedException) {
                                Thread.currentThread().interrupt()
                                throw IllegalStateException(exception)
                            }
                        })
                })
                stateUpdated.await()
                val retention: Future<*> = executor.submit(Runnable {
                    TransactionTemplate(transactionManager)
                        .executeWithoutResult(Consumer { ignored: TransactionStatus ->
                            service.applyAndRebuild(
                                connectionId, policy, Instant.parse("2026-09-21T00:00:00Z")
                            )
                        })
                })
                Thread.sleep(200)
                Assertions.assertThat(retention.isDone()).isFalse()
                allowCommit.countDown()
                preference.get()
                retention.get()
            }
            Assertions.assertThat<EpisodeRecord?>(repository.findEpisode(connectionId, episodeId)).get().satisfies(
                ThrowingConsumer { episode: EpisodeRecord ->
                    Assertions.assertThat(episode.important).isTrue()
                    Assertions.assertThat(episode.hidden).isTrue()
                })
            Assertions.assertThat(fillCount(jdbc, connectionId)).isEqualTo(2)
        })
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun backfillOpeningFillChangeMovesPreferencesRemovesStaleFlipAndPreservesFunding() {
        withSchema(Scenario { jdbc: JdbcTemplate?, repository: TradingJournalRepository? ->
            val connectionId = repository!!.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "a", "alias-a"
            )
            val openedAt = Instant.parse("2024-01-01T00:00:00Z")
            repository.saveFills(
                connectionId, java.util.List.of<ImportedFill>(
                    fillWithQuantity(20L, "BUY", "BOTH", "1", BigDecimal.ZERO, openedAt.plusSeconds(10)),
                    fillWithQuantity(21L, "SELL", "BOTH", "2", BigDecimal.ONE, openedAt.plusSeconds(20)),
                    hedgeFill(30L, "BUY", "LONG", BigDecimal.ZERO, openedAt.plusSeconds(3600)),
                    hedgeFill(31L, "SELL", "LONG", BigDecimal.ONE, openedAt.plusSeconds(3660))
                )
            )
            jdbc!!.update(
                """insert into trading_ledger_event (
    connection_id, exchange_transaction_id, event_type, income_type, asset, symbol,
    amount, occurred_at_epoch_ms, occurred_at, created_at
) values (?, 201, 'FUNDING_FEE', 'FUNDING_FEE', 'USDT', 'BTCUSDT', -0.25, ?, ?, now())""", connectionId, openedAt.plusSeconds(15).toEpochMilli(),
                Timestamp.from(openedAt.plusSeconds(15))
            )
            val reconstructor = PositionEpisodeReconstructor()
            val initialDrafts = reconstructor.reconstruct(repository.findAllFills(connectionId))
            val importantIndex = IntStream.range(0, initialDrafts.size)
                .filter(IntPredicate { index: Int ->
                    "BOTH" == initialDrafts.get(index).positionKey
                            && "LONG" == initialDrafts.get(index).direction
                })
                .findFirst().orElseThrow()
            repository.replaceEpisodes(
                connectionId,
                initialDrafts,
                java.util.Map.of<Int, BigDecimal>(importantIndex, BigDecimal("-0.25"))
            )
            val oldImportantId: Long = jdbc.queryForObject<Long>(
                """select id from trading_position_episode
where connection_id = ? and position_key = 'BOTH' and direction = 'LONG'""", Long::class.java, connectionId
            )!!
            val staleFlipId: Long = jdbc.queryForObject<Long>(
                """select id from trading_position_episode
where connection_id = ? and position_key = 'BOTH' and direction = 'SHORT'""", Long::class.java, connectionId
            )!!
            val hedgeId: Long = jdbc.queryForObject<Long>(
                """select id from trading_position_episode
where connection_id = ? and position_key = 'LONG' and direction = 'LONG'""", Long::class.java, connectionId
            )!!
            repository.updateMemo(connectionId, oldImportantId, "backfill preference")
            repository.updateEpisodeState(connectionId, oldImportantId, true, true)
            repository.updateMemo(connectionId, hedgeId, "separate hedge")

            repository.saveFills(
                connectionId, java.util.List.of<ImportedFill>(
                    fillWithQuantity(10L, "BUY", "BOTH", "1", BigDecimal.ZERO, openedAt)
                )
            )
            val dataSource = requireNotNull(jdbc.dataSource)
            val transactions = TransactionTemplate(DataSourceTransactionManager(dataSource))
            val service = retentionService(repository, reconstructor)
            transactions.executeWithoutResult(Consumer { ignored: TransactionStatus ->
                service.applyAndRebuild(
                    connectionId,
                    JournalPolicy(JournalTier.FREE, 1, 100, 100),
                    Instant.parse("2024-09-21T00:00:00Z")
                )
            })

            Assertions.assertThat(episodeCount(jdbc, connectionId)).isEqualTo(2)
            Assertions.assertThat<EpisodeRecord?>(repository.findEpisode(connectionId, oldImportantId)).isEmpty()
            Assertions.assertThat<EpisodeRecord?>(repository.findEpisode(connectionId, staleFlipId)).isEmpty()
            val canonicalId: Long = jdbc.queryForObject<Long>(
                """select id from trading_position_episode
where connection_id = ? and position_key = 'BOTH' and direction = 'LONG'""", Long::class.java, connectionId
            )!!
            Assertions.assertThat(canonicalId).isNotEqualTo(oldImportantId)
            Assertions.assertThat<EpisodeRecord?>(repository.findEpisode(connectionId, canonicalId)).get().satisfies(
                ThrowingConsumer { episode: EpisodeRecord ->
                    Assertions.assertThat(episode.memo).isEqualTo("backfill preference")
                    Assertions.assertThat(episode.important).isTrue()
                    Assertions.assertThat(episode.hidden).isTrue()
                    Assertions.assertThat(episode.fundingFee).isEqualByComparingTo("-0.25")
                    Assertions.assertThat(episode.netPnl).isEqualByComparingTo("0.75")
                })
            Assertions.assertThat<EpisodeRecord?>(repository.findEpisode(connectionId, hedgeId)).get().satisfies(
                ThrowingConsumer { episode: EpisodeRecord ->
                    Assertions.assertThat(episode.memo).isEqualTo("separate hedge")
                    Assertions.assertThat(episode.important).isFalse()
                    Assertions.assertThat(episode.hidden).isFalse()
                })
            Assertions.assertThat(
                jdbc.queryForObject<Int>(
                    """select count(*) from trading_ledger_event
where connection_id = ? and exchange_transaction_id = 201""", Int::class.java, connectionId
                )
            ).isOne()
        })
    }

    @kotlin.Throws(InterruptedException::class)
    private fun updateImportant(
        transactionManager: DataSourceTransactionManager,
        query: TradingJournalQueryService,
        episodeId: Long,
        ready: CountDownLatch,
        start: CountDownLatch
    ): Any? {
        ready.countDown()
        start.await()
        try {
            return TransactionTemplate(transactionManager).execute<EpisodeState?>(TransactionCallback { ignored: TransactionStatus ->
                query.updateEpisodeState(
                    1L,
                    episodeId,
                    true,
                    null
                )
            }
            )
        } catch (exception: RuntimeException) {
            return exception
        }
    }

    private fun retentionService(
        repository: TradingJournalRepository?,
        reconstructor: PositionEpisodeReconstructor?
    ): TradingJournalRetentionService {
        return TradingJournalRetentionService(
            repository!!, reconstructor!!, TradingJournalFillRetentionPolicy(),
            TradingJournalPolicyService(repository, Clock.systemUTC())
        )
    }

    private fun saveRoundTrip(
        repository: TradingJournalRepository,
        connectionId: Long,
        firstTradeId: Long,
        openedAt: Instant
    ) {
        repository.saveFills(
            connectionId, java.util.List.of<ImportedFill>(
                fill(firstTradeId, "BUY", BigDecimal.ZERO, openedAt),
                fill(firstTradeId + 1, "SELL", BigDecimal.ONE, openedAt.plusSeconds(60))
            )
        )
    }

    private fun fill(tradeId: Long, side: String?, realizedPnl: BigDecimal?, at: Instant): ImportedFill {
        return ImportedFill(
            tradeId, tradeId + 100000, "BTCUSDT", side, "BOTH", BigDecimal("100"),
            BigDecimal.ONE, BigDecimal("100"), BigDecimal.ZERO, "USDT", realizedPnl,
            at.toEpochMilli(), false
        )
    }

    private fun hedgeFill(
        tradeId: Long,
        side: String?,
        positionSide: String?,
        realizedPnl: BigDecimal?,
        at: Instant
    ): ImportedFill { return fillWithQuantity(tradeId, side, positionSide, "1", realizedPnl, at) }

    private fun fillWithQuantity(
        tradeId: Long,
        side: String?,
        positionSide: String?,
        quantity: String,
        realizedPnl: BigDecimal?,
        at: Instant
    ): ImportedFill {
        val parsedQuantity = BigDecimal(quantity)
        return ImportedFill(
            tradeId, tradeId + 100000, "BTCUSDT", side, positionSide, BigDecimal("100"),
            parsedQuantity, BigDecimal("100").multiply(parsedQuantity), BigDecimal.ZERO,
            "USDT", realizedPnl, at.toEpochMilli(), false
        )
    }

    private fun financialCount(jdbc: JdbcTemplate, connectionId: Long): Int {
        return jdbc.queryForObject<Int>(
            """select (select count(*) from trading_ledger_event where connection_id = ?)
     + (select count(*) from trading_wallet_transaction where connection_id = ?)""", Int::class.java, connectionId, connectionId
        )!!
    }

    private fun walletCount(jdbc: JdbcTemplate, connectionId: Long): Int {
        return jdbc.queryForObject<Int>(
            "select count(*) from trading_wallet_transaction where connection_id = ?",
            Int::class.java,
            connectionId
        )!!
    }

    private fun fillCount(jdbc: JdbcTemplate, connectionId: Long): Int {
        return jdbc.queryForObject<Int>(
            "select count(*) from trading_fill where connection_id = ?", Int::class.java, connectionId
        )!!
    }

    private fun episodeCount(jdbc: JdbcTemplate, connectionId: Long): Int {
        return jdbc.queryForObject<Int>(
            "select count(*) from trading_position_episode where connection_id = ?", Int::class.java, connectionId
        )!!
    }

    @kotlin.Throws(Exception::class)
    private fun withSchema(scenario: Scenario) { withSchema("latest", scenario) }

    @kotlin.Throws(Exception::class)
    private fun withSchema(target: String?, scenario: Scenario) {
        val schema = "trading_retention_it_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .target(target)
            .cleanDisabled(false)
            .load()
        try {
            flyway.migrate()
            connection().use { connection ->
                connection.createStatement().use { statement ->
                    connection.setSchema(schema)
                    statement.executeUpdate(
                        """insert into user_account (
    id, google_sub, email, email_verified, nickname, name, status, role,
    last_login_at, created_at, updated_at
) values
    (1, 'sub-a', 'a@example.com', true, 'journal-a', 'User A', 'ACTIVE', 'USER',
        now(), now(), now()),
    (2, 'sub-b', 'b@example.com', true, 'journal-b', 'User B', 'ACTIVE', 'USER',
        now(), now(), now())"""
                    )
                    statement.executeUpdate(
                        """insert into market_symbol (
    id, exchange, market_type, symbol, quote_asset, status, listing_id, display_name,
    asset_class, instrument_type, product_form, created_at, updated_at, first_seen_at, last_seen_at
) values (
    1, 'BINANCE', 'USD_M_FUTURES', 'BTCUSDT', 'USDT', 'TRADING',
    'binance-perp-btcusdt', 'BTC/USDT Perp', 'crypto', 'perpetual_future', 'derivative',
    now(), now(), now(), now())"""
                    )
                }
            }
            HikariDataSource().use { dataSource ->
                dataSource.jdbcUrl = schemaUrl(required("TEST_DB_URL"), schema)
                dataSource.username = required("TEST_DB_USERNAME")
                dataSource.password = required("TEST_DB_PASSWORD")
                // Keep concurrent transactions on separate connections without opening a socket for every SQL statement.
                dataSource.maximumPoolSize = 4
                dataSource.minimumIdle = 2
                val jdbc = JdbcTemplate(dataSource)
                scenario.run(jdbc, TradingJournalRepository(jdbc))
            }
        } finally {
            flyway.clean()
        }
    }

    @kotlin.Throws(Exception::class)
    private fun connection(): Connection {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        )
    }

    private fun schemaUrl(url: String, schema: String?): String {
        return url + (if (url.contains("?")) "&" else "?") + "currentSchema=" + schema
    }

    private fun required(name: String?): String {
        val value = System.getenv(name)
        check(!(value == null || value.isBlank())) { name + " is required." }
        return value
    }

    private fun interface Scenario {
        @kotlin.Throws(Exception::class)
        fun run(jdbc: JdbcTemplate?, repository: TradingJournalRepository?)
    }
}
