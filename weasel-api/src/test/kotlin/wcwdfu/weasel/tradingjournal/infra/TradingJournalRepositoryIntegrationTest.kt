package wcwdfu.weasel.tradingjournal.infra

import java.util.ArrayList
import java.util.Comparator
import java.util.UUID
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedWalletTransaction
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.assertj.core.api.ThrowingConsumer
import org.assertj.core.api.iterable.ThrowingExtractor
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.*
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.*
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceSyncRequestCheckpoint
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException
import wcwdfu.weasel.tradingjournal.service.TradingJournalExecution
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService
import java.math.BigDecimal
import java.sql.Connection
import java.sql.DriverManager
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Consumer
import java.util.function.Supplier

@Tag("medium")
class TradingJournalRepositoryIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun importsIdempotentlyAndPreservesEpisodeIdentityAndMemoAcrossRebuild() {
        val schema = "trading_journal_it_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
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
) values (1, 'sub', 'user@example.com', true, 'journal-user', 'User', 'ACTIVE', 'USER',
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
            val dataSource = DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            )
            val repository = TradingJournalRepository(JdbcTemplate(dataSource))
            val connectionId = repository.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "fingerprint", "alias-a"
            )
            val fill = ImportedFill(
                101, 201, "BTCUSDT", "BUY", "BOTH", BigDecimal("60000.123456789012345678"),
                BigDecimal("0.01"), BigDecimal("600.001234567890123457"),
                BigDecimal("0.1"), "USDT", BigDecimal.ZERO, 1700000000123L, false
            )
            Assertions.assertThat(repository.saveFills(connectionId, java.util.List.of<ImportedFill>(fill))).isEqualTo(1)
            Assertions.assertThat(repository.saveFills(connectionId, java.util.List.of<ImportedFill>(fill))).isZero()
            val transfer = ImportedLedgerEvent(
                301, "TRANSFER", "USDT", "", BigDecimal("500"), 1700000000456L
            )
            val withdrawal = ImportedLedgerEvent(
                303, "TRANSFER", "USDT", "", BigDecimal("-300"), 1700000000654L
            )
            val funding = ImportedLedgerEvent(
                302, "FUNDING_FEE", "USDT", "BTCUSDT", BigDecimal("-0.25"), 1700000000789L
            )
            Assertions.assertThat(
                repository.saveLedgerEvents(
                    connectionId,
                    java.util.List.of<ImportedLedgerEvent>(transfer, withdrawal, funding)
                )
            )
                .isEqualTo(3)
            Assertions.assertThat(
                repository.saveLedgerEvents(
                    connectionId,
                    java.util.List.of<ImportedLedgerEvent>(transfer, withdrawal, funding)
                )
            )
                .isZero()
            Assertions.assertThat<LedgerEventRecord?>(
                repository.findLedgerEvents(
                    connectionId, repository.maxLedgerEventId(connectionId), null, null, null, null,
                    "FUTURES_WALLET_TRANSFER", 10
                )
            ).hasSize(2)
                .anySatisfy(ThrowingConsumer { event: LedgerEventRecord ->
                    Assertions.assertThat(event.amount).isEqualByComparingTo("500")
                })
                .anySatisfy(ThrowingConsumer { event: LedgerEventRecord ->
                    Assertions.assertThat(event.amount).isEqualByComparingTo("-300")
                })
            val financialFrom = Instant.parse("2023-11-14T00:00:00Z")
            val financialTo = Instant.parse("2023-11-15T00:00:00Z")
            Assertions.assertThat<DailyFinancialRecord?>(
                repository.dailyTradeFinancials(
                    connectionId,
                    financialFrom,
                    financialTo
                )
            )
                .singleElement()
                .satisfies(ThrowingConsumer { day: DailyFinancialRecord ->
                    Assertions.assertThat(day.commission).isEqualByComparingTo("0.1")
                })
            Assertions.assertThat<DailyFinancialRecord?>(
                repository.dailyFunding(
                    connectionId,
                    financialFrom,
                    financialTo
                )
            )
                .singleElement()
                .satisfies(ThrowingConsumer { day: DailyFinancialRecord ->
                    Assertions.assertThat(day.fundingFee).isEqualByComparingTo("-0.25")
                })
            Assertions.assertThat<DailyTransferRecord?>(
                repository.dailyTransfers(
                    connectionId,
                    financialFrom,
                    financialTo
                )
            )
                .singleElement()
                .satisfies(ThrowingConsumer { day: DailyTransferRecord ->
                    Assertions.assertThat(day.deposits).isEqualByComparingTo("500")
                    Assertions.assertThat(day.withdrawals).isEqualByComparingTo("300")
                })

            val jobId = UUID.randomUUID()
            val from = Instant.parse("2025-09-20T00:00:00Z")
            val to = Instant.parse("2026-09-20T00:00:00Z")
            repository.createJob(jobId, connectionId, "INITIAL", from, to)
            repository.createDownloadWindows(
                jobId, java.util.List.of<DownloadWindow>(
                    DownloadWindow("TRADE", from, to),
                    DownloadWindow("INCOME", from, to)
                )
            )
            Assertions.assertThat<UUID?>(repository.findActiveJobId(connectionId)).contains(jobId)
            val retryAt = Instant.now().minusSeconds(1)
            repository.waitForRateLimit(jobId, "BINANCE_RATE_LIMIT_WAIT", retryAt, to)
            Assertions.assertThat(repository.findJob(connectionId, jobId).orElseThrow().status)
                .isEqualTo("WAITING_RATE_LIMIT")
            Assertions.assertThat<UUID?>(repository.findActiveJobId(connectionId)).contains(jobId)
            Assertions.assertThatThrownBy(ThrowingCallable {
                repository.createJob(
                    UUID.randomUUID(),
                    connectionId,
                    "INCREMENTAL",
                    from,
                    to
                )
            })
                .isInstanceOf(DuplicateKeyException::class.java)
            val jobs = TradingJournalJobRepository(
                JdbcTemplate(dataSource),
                DataSourceTransactionManager(dataSource),
                Duration.ofSeconds(120), Duration.ofSeconds(20)
            )
            val claimed = jobs.claimNext("blue")!!.orElseThrow()
            Assertions.assertThat<UUID?>(claimed.id).isEqualTo(jobId)
            Assertions.assertThat(claimed.asOf).isEqualTo(to)
            Assertions.assertThat<Claim?>(jobs.claimNext("green")).isEmpty()
            val execution = TradingJournalExecution(jobs)
            val checkpoints = BinanceSyncRequestCheckpoint(
                JdbcTemplate(dataSource), ObjectMapper(), execution
            )
            val fetches = AtomicInteger()
            execution.inJob(claimed, Runnable {
                checkpoints.inJob(jobId, Runnable {
                    for (attempt in 0..1) {
                        val page = checkpoints.read(
                            "/sapi/v1/capital/deposit/hisrec",
                            java.util.Map.of<String, String>("offset", "0"),
                            Supplier {
                                fetches.incrementAndGet()
                                ObjectMapper().readTree(
                                    "[{\"id\":\"fixture\",\"coin\":\"USDT\","
                                            + "\"amount\":\"1\",\"status\":1,\"insertTime\":123,\"address\":\"sensitive\",\"addressTag\":\"secret-tag\"}]"
                                )
                            })
                        Assertions.assertThat(page!!.get(0).path("id").asText()).isEqualTo("fixture")
                    }
                })
            })
            Assertions.assertThat(fetches.get()).isEqualTo(1)
            Assertions.assertThat(
                JdbcTemplate(dataSource).queryForObject<String>(
                    "select response_json from trading_sync_http_checkpoint where sync_job_id = ?",
                    String::class.java,
                    jobId
                )
            )
                .doesNotContain("address", "sensitive", "secret-tag")
            checkpoints.clear(jobId)
            Assertions.assertThat(
                JdbcTemplate(dataSource).queryForObject<Int>(
                    "select count(*) from trading_sync_http_checkpoint", Int::class.java
                )
            ).isZero()
            val quotaAt = Instant.now()
            Assertions.assertThat(repository.reserveArchiveRequest(connectionId, "TRADE", quotaAt)).isTrue()
            repository.releaseRejectedArchiveRequest(connectionId, "TRADE", quotaAt)
            Assertions.assertThat(
                JdbcTemplate(dataSource).queryForObject<Int>(
                    "select count(*) from trading_archive_request_usage", Int::class.java
                )
            ).isZero()
            Assertions.assertThat<DownloadWindowRecord?>(repository.findDownloadWindows(jobId))
                .extracting<String?, RuntimeException?>(
                    DownloadWindowRecord::kind
                ).containsExactlyInAnyOrder("TRADE", "INCOME")
            repository.failJob(
                jobId, "BINANCE_API_KEY_UNSAFE_PERMISSIONS",
                mutableListOf<String>("enableFutures", "enableWithdrawals")
            )
            Assertions.assertThat<SyncJobRecord?>(repository.findJob(connectionId, jobId).orElseThrow()).satisfies(
                ThrowingConsumer { job: SyncJobRecord ->
                    Assertions.assertThat(job.status).isEqualTo("FAILED")
                    Assertions.assertThat(job.errorCode).isEqualTo("BINANCE_API_KEY_UNSAFE_PERMISSIONS")
                    Assertions.assertThat<String?>(job.enabledPermissions)
                        .containsExactly("enableFutures", "enableWithdrawals")
                })
            Assertions.assertThat(repository.resumeJob(jobId, Instant.now())).isTrue()
            Assertions.assertThat<String?>(repository.findJob(connectionId, jobId).orElseThrow().enabledPermissions)
                .isEmpty()

            val reconstructor = PositionEpisodeReconstructor()
            val drafts = reconstructor.reconstruct(repository.findAllFills(connectionId))
            repository.replaceEpisodes(connectionId, drafts, java.util.Map.of<Int, BigDecimal>())
            val episodeId: Long = repository.findEpisodes(
                connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
                "BTCUSDT", "BOTH", null, 10
            ).first().id
            repository.updateMemo(connectionId, episodeId, "preserve me")
            repository.updateEpisodeState(connectionId, episodeId, true, true)
            repository.replaceEpisodes(connectionId, drafts, java.util.Map.of<Int, BigDecimal>())

            val rebuilt = repository.findEpisode(connectionId, episodeId).orElseThrow()
            Assertions.assertThat(rebuilt.id).isEqualTo(episodeId)
            Assertions.assertThat(rebuilt.memo).isEqualTo("preserve me")
            Assertions.assertThat(rebuilt.important).isTrue()
            Assertions.assertThat(rebuilt.hidden).isTrue()
            Assertions.assertThat(rebuilt.entryQuantity).isEqualByComparingTo("0.01")
            Assertions.assertThat(rebuilt.averageEntryPrice).isEqualByComparingTo("60000.123456789012345678")
            Assertions.assertThat(rebuilt.initialEntryPrice).isEqualByComparingTo("60000.123456789012345678")
            Assertions.assertThat(rebuilt.averageExitPrice).isNull()
            Assertions.assertThat(rebuilt.finalExitPrice).isNull()
            Assertions.assertThat(rebuilt.fillCount).isOne()
            Assertions.assertThat<EpisodeRecord?>(
                repository.findEpisodes(
                    connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
                    null, null, null, null, "VISIBLE", 10
                )
            ).isEmpty()
            Assertions.assertThat<EpisodeRecord?>(
                repository.findEpisodes(
                    connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
                    "BTCUSDT", "BOTH", null, true, "HIDDEN", 10
                )
            ).singleElement().satisfies(ThrowingConsumer { hiddenEpisode: EpisodeRecord ->
                Assertions.assertThat(hiddenEpisode.id).isEqualTo(episodeId)
                Assertions.assertThat(hiddenEpisode.important).isTrue()
                Assertions.assertThat(hiddenEpisode.hidden).isTrue()
            })
            Assertions.assertThat<HiddenEpisodeCountRecord?>(
                repository.countHiddenEpisodesByDate(
                    connectionId, null, null, "BTCUSDT", "BOTH", null, true, "Asia/Seoul"
                )
            ).singleElement().satisfies(ThrowingConsumer { count: HiddenEpisodeCountRecord ->
                Assertions.assertThat(count.date).isEqualTo(LocalDate.of(2023, 11, 15))
                Assertions.assertThat(count.count).isOne()
            })
            val calendarFrom = Instant.parse("2023-11-14T00:00:00Z")
            val calendarTo = Instant.parse("2023-11-16T00:00:00Z")
            Assertions.assertThat<EpisodeCalendarRecord?>(
                repository.episodeCalendar(
                    connectionId, calendarFrom, calendarTo, "BTCUSDT", "BOTH", null,
                    true, "HIDDEN", "Asia/Seoul"
                )
            ).singleElement().satisfies(ThrowingConsumer { day: EpisodeCalendarRecord ->
                Assertions.assertThat(day.date).isEqualTo(LocalDate.of(2023, 11, 15))
                Assertions.assertThat(day.pnlAsset).isEqualTo("USDT")
                Assertions.assertThat(day.count).isOne()
                Assertions.assertThat(day.netPnl).isEqualByComparingTo(rebuilt.netPnl)
            })
            Assertions.assertThat<EpisodeCalendarRecord?>(
                repository.episodeCalendar(
                    connectionId, calendarFrom, calendarTo, "BTCUSDT", "BOTH", null,
                    true, "VISIBLE", "Asia/Seoul"
                )
            ).isEmpty()
            repository.completeJob(jobId, connectionId, "FREE", 3, from, to)
            Assertions.assertThat<ConnectionCoverageRecord?>(repository.findConnectionCoverage(connectionId)).satisfies(
                ThrowingConsumer { coverage: ConnectionCoverageRecord ->
                    Assertions.assertThat(coverage.lastSyncedJournalTier).isEqualTo("FREE")
                    Assertions.assertThat(coverage.historyYears).isEqualTo(3)
                    Assertions.assertThat(coverage.coverageFrom).isEqualTo(from)
                    Assertions.assertThat(coverage.coverageTo).isEqualTo(to)
                })
            Assertions.assertThat(repository.findConnectionById(connectionId).orElseThrow().lastSyncedAt).isEqualTo(to)
            val backfillJob = UUID.randomUUID()
            val olderFrom = Instant.parse("2020-01-01T00:00:00Z")
            repository.createJob(backfillJob, connectionId, "BACKFILL", olderFrom, from.minusMillis(1))
            repository.completeJob(backfillJob, connectionId, "PAID", 6, olderFrom, from.minusMillis(1))
            Assertions.assertThat<ConnectionCoverageRecord?>(repository.findConnectionCoverage(connectionId)).satisfies(
                ThrowingConsumer { coverage: ConnectionCoverageRecord ->
                    Assertions.assertThat(coverage.historyYears).isEqualTo(6)
                    Assertions.assertThat(coverage.coverageFrom).isEqualTo(olderFrom)
                    Assertions.assertThat(coverage.coverageTo).isEqualTo(to)
                })
            Assertions.assertThat(repository.findConnectionById(connectionId).orElseThrow().lastSyncedAt).isEqualTo(to)

            repository.rebuildSymbolSummary(connectionId)
            Assertions.assertThat<SymbolSummaryRecord?>(repository.findSymbolSummaries(connectionId)).isEmpty()
            repository.saveFills(
                connectionId, java.util.List.of<ImportedFill>(
                    fill(102L, "SELL", "10", Instant.ofEpochMilli(1700000001123L)),
                    fill(103L, "BUY", "0", Instant.ofEpochMilli(1700000002123L)),
                    fill(104L, "SELL", "-4", Instant.ofEpochMilli(1700000003123L))
                )
            )
            repository.replaceEpisodes(
                connectionId,
                reconstructor.reconstruct(repository.findAllFills(connectionId)),
                java.util.Map.of<Int, BigDecimal>()
            )
            repository.rebuildSymbolSummary(connectionId)
            Assertions.assertThat<SymbolSummaryRecord?>(repository.findSymbolSummaries(connectionId)).singleElement()
                .satisfies(
                    ThrowingConsumer { summary: SymbolSummaryRecord ->
                        Assertions.assertThat(summary.symbol).isEqualTo("BTCUSDT")
                        Assertions.assertThat(summary.pnlAsset).isEqualTo("USDT")
                        Assertions.assertThat(summary.closedEpisodeCount).isEqualTo(2)
                        Assertions.assertThat(summary.grossProfit).isEqualByComparingTo("9.9")
                        Assertions.assertThat(summary.grossLoss).isEqualByComparingTo("4")
                        Assertions.assertThat(summary.netPnl).isEqualByComparingTo("5.9")
                        Assertions.assertThat(summary.incompleteFinancialEpisodeCount).isZero()
                    })
        } finally {
            flyway.clean()
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun isolatesEveryUserScopedReadAndCapsDetailChartAtFillCandle() {
        val schema = "trading_journal_scope_it_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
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
    (1, 'sub-a', 'a@example.com', true, 'journal-a', 'User A', 'ACTIVE', 'ADMIN',
        now(), now(), now()),
    (2, 'sub-b', 'b@example.com', true, 'journal-b', 'User B', 'ACTIVE', 'ADMIN',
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
                    statement.executeUpdate(
                        """create table kline_candle_test_partition partition of kline_candle
for values from ('2025-01-01') to ('2027-01-01')"""
                    )
                }
            }
            val dataSource = DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            )
            val jdbc = JdbcTemplate(dataSource)
            val repository = TradingJournalRepository(jdbc)
            val query = TradingJournalQueryService(
                repository,
                ObjectMapper(),
                PositionEpisodeActionAggregator(),
                TradingJournalPolicyService(repository, Clock.systemUTC()),
                Clock.systemUTC()
            )
            val connectionA = repository.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4), "fingerprint-a", "alias-a"
            )
            val replacedConnectionA = repository.upsertConnection(
                1L, byteArrayOf(5), byteArrayOf(6), byteArrayOf(7), byteArrayOf(8), "fingerprint-a-updated", "alias-a"
            )
            val connectionB = repository.upsertConnection(
                2L, byteArrayOf(9), byteArrayOf(10), byteArrayOf(11), byteArrayOf(12), "fingerprint-b", "alias-b"
            )
            Assertions.assertThat(replacedConnectionA).isEqualTo(connectionA)
            Assertions.assertThat(
                jdbc.queryForObject<Int>(
                    "select count(*) from trading_exchange_connection where user_account_id = 1", Int::class.java
                )
            ).isOne()

            val fillAtA = Instant.parse("2026-01-02T00:02:03.456Z")
            val fillAtB = Instant.parse("2026-02-02T00:02:03.789Z")
            val episodeA = saveOpenEpisode(repository, connectionA, 101L, fillAtA)
            val episodeB = saveOpenEpisode(repository, connectionB, 101L, fillAtB)
            repository.saveLedgerEvents(
                connectionA, java.util.List.of<ImportedLedgerEvent>(
                    ImportedLedgerEvent(
                        301L, "TRANSFER", "USDT", "", BigDecimal("10"), fillAtA.toEpochMilli()
                    )
                )
            )
            repository.saveLedgerEvents(
                connectionB, java.util.List.of<ImportedLedgerEvent>(
                    ImportedLedgerEvent(
                        301L, "TRANSFER", "USDT", "", BigDecimal("20"), fillAtB.toEpochMilli()
                    )
                )
            )
            repository.saveWalletTransactions(
                connectionA, java.util.List.of<ImportedWalletTransaction>(
                    ImportedWalletTransaction(
                        "DEPOSIT", "shared-record", "USDT", BigDecimal("30"), null, "ETH",
                        "1", "COMPLETED", "tx-a", fillAtA, fillAtA.plusSeconds(60)
                    )
                )
            )
            repository.saveWalletTransactions(
                connectionB, java.util.List.of<ImportedWalletTransaction>(
                    ImportedWalletTransaction(
                        "DEPOSIT", "shared-record", "USDT", BigDecimal("40"), null, "ETH",
                        "1", "COMPLETED", "tx-b", fillAtB, fillAtB.plusSeconds(60)
                    )
                )
            )
            val jobA = UUID.randomUUID()
            val jobB = UUID.randomUUID()
            val rangeFrom = Instant.parse("2025-01-01T00:00:00Z")
            val rangeTo = Instant.parse("2027-01-01T00:00:00Z")
            repository.createJob(jobA, connectionA, "INCREMENTAL", rangeFrom, rangeTo)
            repository.createJob(jobB, connectionB, "INCREMENTAL", rangeFrom, rangeTo)

            jdbc.update(
                """insert into kline_candle (
    market_symbol_id, interval_code, open_time, close_time,
    source_open_time, source_close_time, source_time_unit,
    open_price, high_price, low_price, close_price, volume, trade_count,
    created_at, updated_at
)
select 1, '5m', candle_open, candle_open + interval '5 minutes' - interval '1 millisecond',
       (extract(epoch from candle_open) * 1000)::bigint,
       (extract(epoch from candle_open + interval '5 minutes' - interval '1 millisecond') * 1000)::bigint,
       'MILLISECONDS', 100, 110, 90, 105, 1, 1, now(), now()
from generate_series(
    timestamptz '2026-01-01T04:00:00Z',
    timestamptz '2026-01-02T00:05:00Z',
    interval '5 minutes'
) as series(candle_open)"""
            )

            val fromEpochMs = rangeFrom.toEpochMilli()
            val toEpochMs = rangeTo.toEpochMilli()
            Assertions.assertThat(query.connection(1L).apiKeyFingerprint).isEqualTo("fingerprint-a-updated")
            Assertions.assertThat(query.connection(2L).apiKeyFingerprint).isEqualTo("fingerprint-b")
            Assertions.assertThat<UUID?>(query.job(1L, jobA).syncId).isEqualTo(jobA)
            assertApiCode(ThrowingCallable { query.job(1L, jobB) }, "TRADING_SYNC_NOT_FOUND")

            Assertions.assertThat<Episode?>(
                query.episodes(
                    1L, fromEpochMs, toEpochMs, 30, null, null, null, null, null, null
                ).items
            )
                .extracting<Long?, RuntimeException?>(ThrowingExtractor { episode: Episode -> episode.id })
                .containsExactly(episodeA)
            Assertions.assertThat<Episode?>(
                query.episodes(
                    2L, fromEpochMs, toEpochMs, 30, null, null, null, null, null, null
                ).items
            )
                .extracting<Long?, RuntimeException?>(ThrowingExtractor { episode: Episode -> episode.id })
                .containsExactly(episodeB)
            assertApiCode(ThrowingCallable { query.detail(1L, episodeB) }, "TRADING_EPISODE_NOT_FOUND")
            assertApiCode(
                ThrowingCallable { query.updateMemo(1L, episodeB, "not allowed") },
                "TRADING_EPISODE_NOT_FOUND"
            )
            assertApiCode(
                ThrowingCallable { query.updateEpisodeState(1L, episodeB, true, null) },
                "TRADING_EPISODE_NOT_FOUND"
            )
            Assertions.assertThat(query.detail(2L, episodeB).episode!!.memo).isEmpty()
            Assertions.assertThat<EventRecord?>(repository.findEpisodeEvents(connectionA, episodeB)).isEmpty()

            val updatedState = query.updateEpisodeState(1L, episodeA, true, true)
            Assertions.assertThat(updatedState.important).isTrue()
            Assertions.assertThat(updatedState.hidden).isTrue()
            Assertions.assertThat<EpisodeRecord?>(repository.findEpisode(connectionA, episodeA)).get().satisfies(
                ThrowingConsumer { episode: EpisodeRecord ->
                    Assertions.assertThat(episode.important).isTrue()
                    Assertions.assertThat(episode.hidden).isTrue()
                })
            query.updateEpisodeState(1L, episodeA, null, false)

            Assertions.assertThat<LedgerEvent?>(
                query.ledger(1L, fromEpochMs, toEpochMs, 30, null, null, null, null).items
            )
                .singleElement()
                .satisfies(ThrowingConsumer { event: LedgerEvent ->
                    Assertions.assertThat(event.amount).isEqualByComparingTo("10")
                })
            Assertions.assertThat<LedgerEvent?>(
                query.ledger(2L, fromEpochMs, toEpochMs, 30, null, null, null, null).items
            )
                .singleElement()
                .satisfies(ThrowingConsumer { event: LedgerEvent ->
                    Assertions.assertThat(event.amount).isEqualByComparingTo("20")
                })
            Assertions.assertThat<WalletTransaction?>(query.walletTransactions(1L, null, null, 1, 10, null).items)
                .singleElement()
                .satisfies(ThrowingConsumer { event: WalletTransaction ->
                    Assertions.assertThat(event.amount).isEqualByComparingTo("30")
                })
            Assertions.assertThat<WalletTransaction?>(query.walletTransactions(2L, null, null, 1, 10, null).items)
                .singleElement()
                .satisfies(ThrowingConsumer { event: WalletTransaction ->
                    Assertions.assertThat(event.amount).isEqualByComparingTo("40")
                })

            val detailA = query.detail(1L, episodeA)
            val chart: Chart = requireNotNull(detailA.events!!.first().charts!!.get("5m"))
            Assertions.assertThat(chart.marker!!.executedAtEpochMs).isEqualTo(fillAtA.toEpochMilli())
            Assertions.assertThat<Candle?>(chart.candles).hasSize(240)
            Assertions.assertThat(chart.candles!!.last().openTimeEpochSeconds)
                .isEqualTo(Instant.parse("2026-01-02T00:00:00Z").getEpochSecond())
            Assertions.assertThat<Candle?>(chart.candles)
                .allSatisfy(ThrowingConsumer { candle: Candle ->
                    Assertions.assertThat(candle.openTimeEpochSeconds)
                        .isLessThanOrEqualTo(fillAtA.getEpochSecond())
                })
            Assertions.assertThat<PresentationAction?>(detailA.actions).singleElement()
                .satisfies(ThrowingConsumer { action: PresentationAction ->
                    Assertions.assertThat(action.id).isEqualTo(
                        episodeA.toString() + ":" + action.representativeEventSequence + "-" + action.representativeEventSequence
                    )
                    Assertions.assertThat(action.type).isEqualTo("INITIAL_ENTRY")
                    Assertions.assertThat(action.aggregated).isFalse()
                    val actionChart: Chart = action.charts!!.get("5m")!!
                    Assertions.assertThat<Candle?>(actionChart.candles).hasSize(241)
                    Assertions.assertThat(actionChart.continuationStartIndex).isEqualTo(240)
                    Assertions.assertThat<ChartContinuationStatus?>(actionChart.continuationStatus)
                        .isEqualTo(ChartContinuationStatus.OPEN_POSITION_120)
                    Assertions.assertThat<FillMarker?>(actionChart.finalExitMarker).isNull()
                    Assertions.assertThat(actionChart.marker!!.executedAtEpochMs).isEqualTo(fillAtA.toEpochMilli())
                    Assertions.assertThat(actionChart.candles!!.last().openTimeEpochSeconds)
                        .isEqualTo(Instant.parse("2026-01-02T00:05:00Z").getEpochSecond())
                })

            val additionalFillsA: MutableList<ImportedFill> = ArrayList<ImportedFill>()
            additionalFillsA.add(fill(102L, "SELL", "1", fillAtA.plusSeconds(3600)))
            val additionalLedgerA: MutableList<ImportedLedgerEvent> = ArrayList<ImportedLedgerEvent>()
            val firstPagedEpisode = Instant.parse("2026-03-01T01:00:00Z")
            for (index in 0..21) {
                val openedAt = firstPagedEpisode.plusSeconds(index * 86400L)
                val entryTradeId = 1000L + index * 2L
                additionalFillsA.add(fill(entryTradeId, "BUY", "0", openedAt))
                additionalFillsA.add(
                    fill(
                        entryTradeId + 1L, "SELL", if (index % 2 == 0) "5" else "-5", openedAt.plusSeconds(3600)
                    )
                )
                additionalLedgerA.add(
                    ImportedLedgerEvent(
                        10000L + index,
                        if (index % 2 == 0) "FUNDING_FEE" else "TRANSFER",
                        "USDT",
                        if (index % 2 == 0) "BTCUSDT" else "",
                        BigDecimal.ONE,
                        openedAt.toEpochMilli()
                    )
                )
            }
            repository.saveFills(connectionA, additionalFillsA)
            repository.saveLedgerEvents(connectionA, additionalLedgerA)
            repository.replaceEpisodes(
                connectionA,
                PositionEpisodeReconstructor().reconstruct(repository.findAllFills(connectionA)),
                java.util.Map.of<Int, BigDecimal>()
            )
            repository.saveFills(
                connectionB,
                java.util.List.of<ImportedFill>(fill(102L, "SELL", "1", fillAtB.plusSeconds(3600)))
            )
            repository.replaceEpisodes(
                connectionB,
                PositionEpisodeReconstructor().reconstruct(repository.findAllFills(connectionB)),
                java.util.Map.of<Int, BigDecimal>()
            )

            val episodePage1 = query.episodes(
                1L, null, null, null, null, 1, null, null, null, null
            ) as EpisodePage
            val episodePage2 = query.episodes(
                1L, null, null, null, null, 2, 10, null, null, null
            ) as EpisodePage
            val episodePage3 = query.episodes(
                1L, null, null, null, null, 3, 10, null, null, null
            ) as EpisodePage
            val episodePage4 = query.episodes(
                1L, null, null, null, null, 4, 10, null, null, null
            ) as EpisodePage
            Assertions.assertThat<Episode?>(episodePage1.items).hasSize(10)
            Assertions.assertThat(episodePage1.page).isOne()
            Assertions.assertThat(episodePage1.size).isEqualTo(10)
            Assertions.assertThat(episodePage1.totalItems).isEqualTo(23)
            Assertions.assertThat(episodePage1.totalPages).isEqualTo(3)
            Assertions.assertThat(episodePage1.hasPrevious).isFalse()
            Assertions.assertThat(episodePage1.hasNext).isTrue()
            Assertions.assertThat<Episode?>(episodePage1.items)
                .extracting<Instant?, RuntimeException?>(Episode::openedAt)
                .isSortedAccordingTo(Comparator.reverseOrder<Instant?>())
            Assertions.assertThat<Episode?>(episodePage2.items).hasSize(10)
            Assertions.assertThat(episodePage2.hasPrevious).isTrue()
            Assertions.assertThat(episodePage2.hasNext).isTrue()
            Assertions.assertThat(episodePage1.items!!.last().openedAt)
                .isAfterOrEqualTo(episodePage2.items!!.first().openedAt)
            Assertions.assertThat<Episode?>(episodePage3.items).hasSize(3)
            Assertions.assertThat(episodePage3.hasPrevious).isTrue()
            Assertions.assertThat(episodePage3.hasNext).isFalse()
            Assertions.assertThat<Episode?>(episodePage4.items).isEmpty()
            Assertions.assertThat(episodePage4.totalItems).isEqualTo(23)
            Assertions.assertThat<Episode?>(episodePage1.items).extracting<Long?, RuntimeException?>(Episode::id)
                .doesNotContain(episodeB)

            val emptyEpisodes = query.episodes(
                1L, null, null, null, null, 1, 10, "ETHUSDT", null, null
            ) as EpisodePage
            Assertions.assertThat<Episode?>(emptyEpisodes.items).isEmpty()
            Assertions.assertThat(emptyEpisodes.totalItems).isZero()
            Assertions.assertThat(emptyEpisodes.totalPages).isZero()
            val profitableEpisodes = query.episodes(
                1L, null, null, null, null, 1, 100, "BTCUSDT", "BOTH", "PROFIT"
            ) as EpisodePage
            Assertions.assertThat(profitableEpisodes.totalItems).isEqualTo(12)
            val selectedDayEpisodes = query.episodes(
                1L,
                Instant.parse("2026-03-01T00:00:00Z").toEpochMilli(),
                Instant.parse("2026-03-02T00:00:00Z").toEpochMilli(),
                null, null, 1, 10, null, null, null
            ) as EpisodePage
            Assertions.assertThat(selectedDayEpisodes.totalItems).isOne()
            val userBEpisodes = query.episodes(
                2L, null, null, null, null, 1, 10, null, null, null
            ) as EpisodePage
            Assertions.assertThat(userBEpisodes.totalItems).isOne()
            Assertions.assertThat<Episode?>(userBEpisodes.items).extracting<Long?, RuntimeException?>(Episode::id)
                .containsExactly(episodeB)

            val ledgerPage = query.ledger(
                1L, null, null, null, null, 1, 10, null
            ) as LedgerPage
            val ledgerPage2 = query.ledger(
                1L, null, null, null, null, 2, 10, null
            ) as LedgerPage
            val ledgerPage3 = query.ledger(
                1L, null, null, null, null, 3, 10, null
            ) as LedgerPage
            val ledgerPage4 = query.ledger(
                1L, null, null, null, null, 4, 10, null
            ) as LedgerPage
            Assertions.assertThat<LedgerEvent?>(ledgerPage.items).hasSize(10)
            Assertions.assertThat(ledgerPage.totalItems).isEqualTo(23)
            Assertions.assertThat(ledgerPage.totalPages).isEqualTo(3)
            Assertions.assertThat<LedgerEvent?>(ledgerPage.items)
                .extracting<Instant?, RuntimeException?>(LedgerEvent::occurredAt)
                .isSortedAccordingTo(Comparator.reverseOrder<Instant?>())
            Assertions.assertThat<LedgerEvent?>(ledgerPage2.items).hasSize(10)
            Assertions.assertThat(ledgerPage2.hasPrevious).isTrue()
            Assertions.assertThat(ledgerPage2.hasNext).isTrue()
            Assertions.assertThat<LedgerEvent?>(ledgerPage3.items).hasSize(3)
            Assertions.assertThat(ledgerPage3.hasPrevious).isTrue()
            Assertions.assertThat(ledgerPage3.hasNext).isFalse()
            Assertions.assertThat<LedgerEvent?>(ledgerPage4.items).isEmpty()
            Assertions.assertThat(ledgerPage4.totalItems).isEqualTo(23)
            val fundingPage = query.ledger(
                1L, null, null, null, null, 1, 100, "FUNDING_FEE"
            ) as LedgerPage
            Assertions.assertThat(fundingPage.totalItems).isEqualTo(11)
            val emptyLedger = query.ledger(
                1L, null, null, null, null, 1, 10, "OTHER"
            ) as LedgerPage
            Assertions.assertThat<LedgerEvent?>(emptyLedger.items).isEmpty()
            Assertions.assertThat(emptyLedger.totalItems).isZero()
            Assertions.assertThat(emptyLedger.totalPages).isZero()
            val selectedDayLedger = query.ledger(
                1L,
                Instant.parse("2026-03-01T00:00:00Z").toEpochMilli(),
                Instant.parse("2026-03-02T00:00:00Z").toEpochMilli(),
                null, null, 1, 10, null
            ) as LedgerPage
            Assertions.assertThat(selectedDayLedger.totalItems).isOne()
            val userBLedger = query.ledger(
                2L, null, null, null, null, 1, 10, null
            ) as LedgerPage
            Assertions.assertThat(userBLedger.totalItems).isOne()
            Assertions.assertThat<LedgerEvent?>(userBLedger.items).singleElement()
                .satisfies(ThrowingConsumer { event: LedgerEvent ->
                    Assertions.assertThat(event.amount).isEqualByComparingTo("20")
                })
        } finally {
            flyway.clean()
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun activeBinanceAccountCanBelongToOnlyOneUserAndDisconnectReleasesIt() {
        val schema = "trading_journal_identity_it_" + UUID.randomUUID().toString().replace("-", "")
        val flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load()
        try {
            flyway.migrate()
            val jdbc = JdbcTemplate(
                DriverManagerDataSource(
                    schemaUrl(required("TEST_DB_URL"), schema),
                    required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
                )
            )
            jdbc.update(
                """insert into user_account (
    id, google_sub, email, email_verified, nickname, name, status, role,
    last_login_at, created_at, updated_at
) values
    (1, 'identity-a', 'identity-a@example.com', true, 'identity-a', 'A', 'ACTIVE', 'USER',
        now(), now(), now()),
    (2, 'identity-b', 'identity-b@example.com', true, 'identity-b', 'B', 'ACTIVE', 'USER',
        now(), now(), now())"""
            )
            val repository = TradingJournalRepository(jdbc)
            val first = repository.upsertConnection(
                1L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4),
                "first-key", "SgsR"
            )
            Assertions.assertThatThrownBy(ThrowingCallable {
                repository.upsertConnection(
                    2L, byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4),
                    "first-key", "SgsR"
                )
            }).isInstanceOf(DuplicateKeyException::class.java)
            Assertions.assertThatThrownBy(ThrowingCallable {
                repository.upsertConnection(
                    2L, byteArrayOf(5), byteArrayOf(6), byteArrayOf(7), byteArrayOf(8),
                    "different-key", "SgsR"
                )
            }).isInstanceOf(DuplicateKeyException::class.java)
            Assertions.assertThat(
                repository.upsertConnection(
                    1L, byteArrayOf(5), byteArrayOf(6), byteArrayOf(7), byteArrayOf(8),
                    "replacement-key", "SgsR"
                )
            ).isEqualTo(first)

            jdbc.update("update trading_exchange_connection set binance_account_alias = null where id = ?", first)
            Assertions.assertThat<UnidentifiedConnectionRecord?>(repository.findUnidentifiedActiveConnections(2L))
                .singleElement()
                .satisfies(ThrowingConsumer { connection: UnidentifiedConnectionRecord ->
                    Assertions.assertThat(
                        connection.id
                    ).isEqualTo(first)
                })
            repository.identifyActiveConnection(first, "replacement-key", "SgsR")
            Assertions.assertThatThrownBy(ThrowingCallable {
                repository.upsertConnection(
                    2L, byteArrayOf(5), byteArrayOf(6), byteArrayOf(7), byteArrayOf(8),
                    "different-key", "SgsR"
                )
            }).isInstanceOf(DuplicateKeyException::class.java)

            repository.disableConnection(1L)
            Assertions.assertThat(
                jdbc.queryForObject<String>(
                    "select binance_account_alias from trading_exchange_connection where id = ?",
                    String::class.java, first
                )
            ).isNull()
            val lateJob = UUID.randomUUID()
            val from = Instant.parse("2026-01-01T00:00:00Z")
            val to = Instant.parse("2026-01-02T00:00:00Z")
            repository.createJob(lateJob, first, "INCREMENTAL", from, to)
            repository.completeJob(lateJob, first, "FREE", 3, from, to)
            Assertions.assertThat(
                jdbc.queryForObject<String>(
                    "select status from trading_exchange_connection where id = ?", String::class.java, first
                )
            ).isEqualTo("DISABLED")
            Assertions.assertThat(
                repository.upsertConnection(
                    2L, byteArrayOf(5), byteArrayOf(6), byteArrayOf(7), byteArrayOf(8),
                    "different-key", "SgsR"
                )
            ).isPositive()
        } finally {
            flyway.clean()
        }
    }

    private fun saveOpenEpisode(
        repository: TradingJournalRepository,
        connectionId: Long,
        tradeId: Long,
        executedAt: Instant
    ): Long {
        val fill = ImportedFill(
            tradeId, tradeId + 1000, "BTCUSDT", "BUY", "BOTH", BigDecimal("60000"),
            BigDecimal("0.01"), BigDecimal("600"), BigDecimal("0.1"), "USDT",
            BigDecimal.ZERO, executedAt.toEpochMilli(), false
        )
        repository.saveFills(connectionId, java.util.List.of<ImportedFill>(fill))
        val drafts = PositionEpisodeReconstructor().reconstruct(repository.findAllFills(connectionId))
        repository.replaceEpisodes(connectionId, drafts, java.util.Map.of<Int, BigDecimal>())
        return repository.findEpisodes(
            connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
            "BTCUSDT", "BOTH", null, 10
        ).first().id
    }

    private fun fill(tradeId: Long, side: String?, realizedPnl: String, executedAt: Instant): ImportedFill {
        return ImportedFill(
            tradeId, tradeId + 100000L, "BTCUSDT", side, "BOTH", BigDecimal("60000"),
            BigDecimal("0.01"), BigDecimal("600"), BigDecimal.ZERO, "USDT",
            BigDecimal(realizedPnl), executedAt.toEpochMilli(), false
        )
    }

    private fun assertApiCode(callable: ThrowingCallable?, code: String?) {
        Assertions.assertThatThrownBy(callable)
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat(exception.code).isEqualTo(code)
                })
    }

    private fun schemaUrl(url: String, schema: String?): String {
        return url + (if (url.contains("?")) "&" else "?") + "currentSchema=" + schema
    }

    @kotlin.Throws(Exception::class)
    private fun connection(): Connection {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        )
    }

    private fun required(name: String?): String {
        val value = System.getenv(name)
        check(!(value == null || value.isBlank())) { name + " is required." }
        return value
    }
}
