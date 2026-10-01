package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedWalletTransaction;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;

@Tag("medium")
class TradingJournalRepositoryIntegrationTest {

    @Test
    void importsIdempotentlyAndPreservesEpisodeIdentityAndMemoAcrossRebuild() throws Exception {
        String schema = "trading_journal_it_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load();
        try {
            flyway.migrate();
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                connection.setSchema(schema);
                statement.executeUpdate("""
                    insert into user_account (
                        id, google_sub, email, email_verified, nickname, name, status, role,
                        last_login_at, created_at, updated_at
                    ) values (1, 'sub', 'user@example.com', true, 'journal-user', 'User', 'ACTIVE', 'USER',
                        now(), now(), now())
                    """);
                statement.executeUpdate("""
                    insert into market_symbol (
                        id, exchange, market_type, symbol, quote_asset, status, listing_id, display_name,
                        asset_class, instrument_type, product_form, created_at, updated_at, first_seen_at, last_seen_at
                    ) values (
                        1, 'BINANCE', 'USD_M_FUTURES', 'BTCUSDT', 'USDT', 'TRADING',
                        'binance-perp-btcusdt', 'BTC/USDT Perp', 'crypto', 'perpetual_future', 'derivative',
                        now(), now(), now(), now())
                    """);
            }

            DriverManagerDataSource dataSource = new DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            );
            TradingJournalRepository repository = new TradingJournalRepository(new JdbcTemplate(dataSource));
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "fingerprint", "alias-a"
            );
            ImportedFill fill = new ImportedFill(
                101, 201, "BTCUSDT", "BUY", "BOTH", new BigDecimal("60000.123456789012345678"),
                new BigDecimal("0.01"), new BigDecimal("600.001234567890123457"),
                new BigDecimal("0.1"), "USDT", BigDecimal.ZERO, 1_700_000_000_123L, false
            );
            assertThat(repository.saveFills(connectionId, List.of(fill))).isEqualTo(1);
            assertThat(repository.saveFills(connectionId, List.of(fill))).isZero();
            ImportedLedgerEvent transfer = new ImportedLedgerEvent(
                301, "TRANSFER", "USDT", "", new BigDecimal("500"), 1_700_000_000_456L
            );
            ImportedLedgerEvent withdrawal = new ImportedLedgerEvent(
                303, "TRANSFER", "USDT", "", new BigDecimal("-300"), 1_700_000_000_654L
            );
            ImportedLedgerEvent funding = new ImportedLedgerEvent(
                302, "FUNDING_FEE", "USDT", "BTCUSDT", new BigDecimal("-0.25"), 1_700_000_000_789L
            );
            assertThat(repository.saveLedgerEvents(connectionId, List.of(transfer, withdrawal, funding)))
                .isEqualTo(3);
            assertThat(repository.saveLedgerEvents(connectionId, List.of(transfer, withdrawal, funding)))
                .isZero();
            assertThat(repository.findLedgerEvents(
                connectionId, repository.maxLedgerEventId(connectionId), null, null, null, null,
                "FUTURES_WALLET_TRANSFER", 10
            )).hasSize(2)
                .anySatisfy(event -> assertThat(event.amount()).isEqualByComparingTo("500"))
                .anySatisfy(event -> assertThat(event.amount()).isEqualByComparingTo("-300"));
            Instant financialFrom = Instant.parse("2023-11-14T00:00:00Z");
            Instant financialTo = Instant.parse("2023-11-15T00:00:00Z");
            assertThat(repository.dailyTradeFinancials(connectionId, financialFrom, financialTo))
                .singleElement()
                .satisfies(day -> assertThat(day.commission()).isEqualByComparingTo("0.1"));
            assertThat(repository.dailyFunding(connectionId, financialFrom, financialTo))
                .singleElement()
                .satisfies(day -> assertThat(day.fundingFee()).isEqualByComparingTo("-0.25"));
            assertThat(repository.dailyTransfers(connectionId, financialFrom, financialTo))
                .singleElement()
                .satisfies(day -> {
                    assertThat(day.deposits()).isEqualByComparingTo("500");
                    assertThat(day.withdrawals()).isEqualByComparingTo("300");
                });

            UUID jobId = UUID.randomUUID();
            Instant from = Instant.parse("2025-09-20T00:00:00Z");
            Instant to = Instant.parse("2026-09-20T00:00:00Z");
            repository.createJob(jobId, connectionId, "INITIAL", from, to);
            repository.createDownloadWindows(jobId, List.of(
                new DownloadWindow("TRADE", from, to),
                new DownloadWindow("INCOME", from, to)
            ));
            assertThat(repository.findActiveJobId(connectionId)).contains(jobId);
            Instant retryAt = Instant.now().minusSeconds(1);
            repository.waitForRateLimit(jobId, "BINANCE_RATE_LIMIT_WAIT", retryAt, to);
            assertThat(repository.findJob(connectionId, jobId).orElseThrow().status()).isEqualTo("WAITING_RATE_LIMIT");
            assertThat(repository.findActiveJobId(connectionId)).contains(jobId);
            assertThatThrownBy(() -> repository.createJob(UUID.randomUUID(), connectionId, "INCREMENTAL", from, to))
                .isInstanceOf(DuplicateKeyException.class);
            var jobs = new TradingJournalJobRepository(new JdbcTemplate(dataSource),
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource),
                java.time.Duration.ofSeconds(120), java.time.Duration.ofSeconds(20));
            var claimed = jobs.claimNext("blue").orElseThrow();
            assertThat(claimed.id()).isEqualTo(jobId);
            assertThat(claimed.asOf()).isEqualTo(to);
            assertThat(jobs.claimNext("green")).isEmpty();
            var execution = new wcwdfu.weasel.tradingjournal.service.TradingJournalExecution(jobs);
            var checkpoints = new wcwdfu.weasel.tradingjournal.infra.binance.BinanceSyncRequestCheckpoint(
                new JdbcTemplate(dataSource), new ObjectMapper(), execution);
            var fetches = new java.util.concurrent.atomic.AtomicInteger();
            execution.inJob(claimed, () -> checkpoints.inJob(jobId, () -> {
                for (int attempt = 0; attempt < 2; attempt++) {
                    var page = checkpoints.read("/sapi/v1/capital/deposit/hisrec", Map.of("offset", "0"), () -> {
                        fetches.incrementAndGet();
                        return new ObjectMapper().readTree("[{\"id\":\"fixture\",\"coin\":\"USDT\","
                            + "\"amount\":\"1\",\"status\":1,\"insertTime\":123,\"address\":\"sensitive\",\"addressTag\":\"secret-tag\"}]");
                    });
                    assertThat(page.get(0).path("id").asText()).isEqualTo("fixture");
                }
            }));
            assertThat(fetches.get()).isEqualTo(1);
            assertThat(new JdbcTemplate(dataSource).queryForObject(
                "select response_json from trading_sync_http_checkpoint where sync_job_id = ?", String.class, jobId))
                .doesNotContain("address", "sensitive", "secret-tag");
            checkpoints.clear(jobId);
            assertThat(new JdbcTemplate(dataSource).queryForObject(
                "select count(*) from trading_sync_http_checkpoint", Integer.class)).isZero();
            Instant quotaAt = Instant.now();
            assertThat(repository.reserveArchiveRequest(connectionId, "TRADE", quotaAt)).isTrue();
            repository.releaseRejectedArchiveRequest(connectionId, "TRADE", quotaAt);
            assertThat(new JdbcTemplate(dataSource).queryForObject(
                "select count(*) from trading_archive_request_usage", Integer.class)).isZero();
            assertThat(repository.findDownloadWindows(jobId)).extracting(
                TradingJournalRepository.DownloadWindowRecord::kind
            ).containsExactlyInAnyOrder("TRADE", "INCOME");
            repository.failJob(jobId, "BINANCE_API_KEY_UNSAFE_PERMISSIONS",
                List.of("enableFutures", "enableWithdrawals"));
            assertThat(repository.findJob(connectionId, jobId).orElseThrow()).satisfies(job -> {
                assertThat(job.status()).isEqualTo("FAILED");
                assertThat(job.errorCode()).isEqualTo("BINANCE_API_KEY_UNSAFE_PERMISSIONS");
                assertThat(job.enabledPermissions()).containsExactly("enableFutures", "enableWithdrawals");
            });
            assertThat(repository.resumeJob(jobId, Instant.now())).isTrue();
            assertThat(repository.findJob(connectionId, jobId).orElseThrow().enabledPermissions()).isEmpty();

            PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();
            var drafts = reconstructor.reconstruct(repository.findAllFills(connectionId));
            repository.replaceEpisodes(connectionId, drafts, Map.of());
            long episodeId = repository.findEpisodes(
                connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
                "BTCUSDT", "BOTH", null, 10
            ).getFirst().id();
            repository.updateMemo(connectionId, episodeId, "preserve me");
            repository.updateEpisodeState(connectionId, episodeId, true, true);
            repository.replaceEpisodes(connectionId, drafts, Map.of());

            var rebuilt = repository.findEpisode(connectionId, episodeId).orElseThrow();
            assertThat(rebuilt.id()).isEqualTo(episodeId);
            assertThat(rebuilt.memo()).isEqualTo("preserve me");
            assertThat(rebuilt.important()).isTrue();
            assertThat(rebuilt.hidden()).isTrue();
            assertThat(rebuilt.entryQuantity()).isEqualByComparingTo("0.01");
            assertThat(rebuilt.averageEntryPrice()).isEqualByComparingTo("60000.123456789012345678");
            assertThat(rebuilt.initialEntryPrice()).isEqualByComparingTo("60000.123456789012345678");
            assertThat(rebuilt.averageExitPrice()).isNull();
            assertThat(rebuilt.finalExitPrice()).isNull();
            assertThat(rebuilt.fillCount()).isOne();
            assertThat(repository.findEpisodes(
                connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
                null, null, null, null, "VISIBLE", 10
            )).isEmpty();
            assertThat(repository.findEpisodes(
                connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
                "BTCUSDT", "BOTH", null, true, "HIDDEN", 10
            )).singleElement().satisfies(hiddenEpisode -> {
                assertThat(hiddenEpisode.id()).isEqualTo(episodeId);
                assertThat(hiddenEpisode.important()).isTrue();
                assertThat(hiddenEpisode.hidden()).isTrue();
            });
            assertThat(repository.countHiddenEpisodesByDate(
                connectionId, null, null, "BTCUSDT", "BOTH", null, true, "Asia/Seoul"
            )).singleElement().satisfies(count -> {
                assertThat(count.date()).isEqualTo(java.time.LocalDate.of(2023, 11, 15));
                assertThat(count.count()).isOne();
            });
            Instant calendarFrom = Instant.parse("2023-11-14T00:00:00Z");
            Instant calendarTo = Instant.parse("2023-11-16T00:00:00Z");
            assertThat(repository.episodeCalendar(
                connectionId, calendarFrom, calendarTo, "BTCUSDT", "BOTH", null,
                true, "HIDDEN", "Asia/Seoul"
            )).singleElement().satisfies(day -> {
                assertThat(day.date()).isEqualTo(java.time.LocalDate.of(2023, 11, 15));
                assertThat(day.pnlAsset()).isEqualTo("USDT");
                assertThat(day.count()).isOne();
                assertThat(day.netPnl()).isEqualByComparingTo(rebuilt.netPnl());
            });
            assertThat(repository.episodeCalendar(
                connectionId, calendarFrom, calendarTo, "BTCUSDT", "BOTH", null,
                true, "VISIBLE", "Asia/Seoul"
            )).isEmpty();
            repository.completeJob(jobId, connectionId, "FREE", 3, from, to);
            assertThat(repository.findConnectionCoverage(connectionId)).satisfies(coverage -> {
                assertThat(coverage.lastSyncedJournalTier()).isEqualTo("FREE");
                assertThat(coverage.historyYears()).isEqualTo(3);
                assertThat(coverage.coverageFrom()).isEqualTo(from);
                assertThat(coverage.coverageTo()).isEqualTo(to);
            });
            assertThat(repository.findConnectionById(connectionId).orElseThrow().lastSyncedAt()).isEqualTo(to);
            UUID backfillJob = UUID.randomUUID();
            Instant olderFrom = Instant.parse("2020-01-01T00:00:00Z");
            repository.createJob(backfillJob, connectionId, "BACKFILL", olderFrom, from.minusMillis(1));
            repository.completeJob(backfillJob, connectionId, "PAID", 6, olderFrom, from.minusMillis(1));
            assertThat(repository.findConnectionCoverage(connectionId)).satisfies(coverage -> {
                assertThat(coverage.historyYears()).isEqualTo(6);
                assertThat(coverage.coverageFrom()).isEqualTo(olderFrom);
                assertThat(coverage.coverageTo()).isEqualTo(to);
            });
            assertThat(repository.findConnectionById(connectionId).orElseThrow().lastSyncedAt()).isEqualTo(to);

            repository.rebuildSymbolSummary(connectionId);
            assertThat(repository.findSymbolSummaries(connectionId)).isEmpty();
            repository.saveFills(connectionId, List.of(
                fill(102L, "SELL", "10", Instant.ofEpochMilli(1_700_000_001_123L)),
                fill(103L, "BUY", "0", Instant.ofEpochMilli(1_700_000_002_123L)),
                fill(104L, "SELL", "-4", Instant.ofEpochMilli(1_700_000_003_123L))
            ));
            repository.replaceEpisodes(
                connectionId, reconstructor.reconstruct(repository.findAllFills(connectionId)), Map.of()
            );
            repository.rebuildSymbolSummary(connectionId);
            assertThat(repository.findSymbolSummaries(connectionId)).singleElement().satisfies(summary -> {
                assertThat(summary.symbol()).isEqualTo("BTCUSDT");
                assertThat(summary.pnlAsset()).isEqualTo("USDT");
                assertThat(summary.closedEpisodeCount()).isEqualTo(2);
                assertThat(summary.grossProfit()).isEqualByComparingTo("9.9");
                assertThat(summary.grossLoss()).isEqualByComparingTo("4");
                assertThat(summary.netPnl()).isEqualByComparingTo("5.9");
                assertThat(summary.incompleteFinancialEpisodeCount()).isZero();
            });
        } finally {
            flyway.clean();
        }
    }

    @Test
    void isolatesEveryUserScopedReadAndCapsDetailChartAtFillCandle() throws Exception {
        String schema = "trading_journal_scope_it_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load();
        try {
            flyway.migrate();
            try (Connection connection = connection(); Statement statement = connection.createStatement()) {
                connection.setSchema(schema);
                statement.executeUpdate("""
                    insert into user_account (
                        id, google_sub, email, email_verified, nickname, name, status, role,
                        last_login_at, created_at, updated_at
                    ) values
                        (1, 'sub-a', 'a@example.com', true, 'journal-a', 'User A', 'ACTIVE', 'ADMIN',
                            now(), now(), now()),
                        (2, 'sub-b', 'b@example.com', true, 'journal-b', 'User B', 'ACTIVE', 'ADMIN',
                            now(), now(), now())
                    """);
                statement.executeUpdate("""
                    insert into market_symbol (
                        id, exchange, market_type, symbol, quote_asset, status, listing_id, display_name,
                        asset_class, instrument_type, product_form, created_at, updated_at, first_seen_at, last_seen_at
                    ) values (
                        1, 'BINANCE', 'USD_M_FUTURES', 'BTCUSDT', 'USDT', 'TRADING',
                        'binance-perp-btcusdt', 'BTC/USDT Perp', 'crypto', 'perpetual_future', 'derivative',
                        now(), now(), now(), now())
                    """);
                statement.executeUpdate("""
                    create table kline_candle_test_partition partition of kline_candle
                    for values from ('2025-01-01') to ('2027-01-01')
                    """);
            }

            DriverManagerDataSource dataSource = new DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            );
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            TradingJournalRepository repository = new TradingJournalRepository(jdbc);
            TradingJournalQueryService query = new TradingJournalQueryService(
                repository,
                new ObjectMapper(),
                new PositionEpisodeActionAggregator(),
                new TradingJournalPolicyService(repository, Clock.systemUTC()),
                Clock.systemUTC()
            );
            long connectionA = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "fingerprint-a", "alias-a"
            );
            long replacedConnectionA = repository.upsertConnection(
                1L, new byte[] {5}, new byte[] {6}, new byte[] {7}, new byte[] {8}, "fingerprint-a-updated", "alias-a"
            );
            long connectionB = repository.upsertConnection(
                2L, new byte[] {9}, new byte[] {10}, new byte[] {11}, new byte[] {12}, "fingerprint-b", "alias-b"
            );
            assertThat(replacedConnectionA).isEqualTo(connectionA);
            assertThat(jdbc.queryForObject(
                "select count(*) from trading_exchange_connection where user_account_id = 1", Integer.class
            )).isOne();

            Instant fillAtA = Instant.parse("2026-01-02T00:02:03.456Z");
            Instant fillAtB = Instant.parse("2026-02-02T00:02:03.789Z");
            long episodeA = saveOpenEpisode(repository, connectionA, 101L, fillAtA);
            long episodeB = saveOpenEpisode(repository, connectionB, 101L, fillAtB);
            repository.saveLedgerEvents(connectionA, List.of(new ImportedLedgerEvent(
                301L, "TRANSFER", "USDT", "", new BigDecimal("10"), fillAtA.toEpochMilli()
            )));
            repository.saveLedgerEvents(connectionB, List.of(new ImportedLedgerEvent(
                301L, "TRANSFER", "USDT", "", new BigDecimal("20"), fillAtB.toEpochMilli()
            )));
            repository.saveWalletTransactions(connectionA, List.of(new ImportedWalletTransaction(
                "DEPOSIT", "shared-record", "USDT", new BigDecimal("30"), null, "ETH",
                "1", "COMPLETED", "tx-a", fillAtA, fillAtA.plusSeconds(60)
            )));
            repository.saveWalletTransactions(connectionB, List.of(new ImportedWalletTransaction(
                "DEPOSIT", "shared-record", "USDT", new BigDecimal("40"), null, "ETH",
                "1", "COMPLETED", "tx-b", fillAtB, fillAtB.plusSeconds(60)
            )));
            UUID jobA = UUID.randomUUID();
            UUID jobB = UUID.randomUUID();
            Instant rangeFrom = Instant.parse("2025-01-01T00:00:00Z");
            Instant rangeTo = Instant.parse("2027-01-01T00:00:00Z");
            repository.createJob(jobA, connectionA, "INCREMENTAL", rangeFrom, rangeTo);
            repository.createJob(jobB, connectionB, "INCREMENTAL", rangeFrom, rangeTo);

            jdbc.update("""
                insert into kline_candle (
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
                ) as series(candle_open)
                """);

            long fromEpochMs = rangeFrom.toEpochMilli();
            long toEpochMs = rangeTo.toEpochMilli();
            assertThat(query.connection(1L).apiKeyFingerprint()).isEqualTo("fingerprint-a-updated");
            assertThat(query.connection(2L).apiKeyFingerprint()).isEqualTo("fingerprint-b");
            assertThat(query.job(1L, jobA).syncId()).isEqualTo(jobA);
            assertApiCode(() -> query.job(1L, jobB), "TRADING_SYNC_NOT_FOUND");

            assertThat(query.episodes(
                1L, fromEpochMs, toEpochMs, 30, null, null, null, null, null, null
            ).items())
                .extracting(episode -> episode.id())
                .containsExactly(episodeA);
            assertThat(query.episodes(
                2L, fromEpochMs, toEpochMs, 30, null, null, null, null, null, null
            ).items())
                .extracting(episode -> episode.id())
                .containsExactly(episodeB);
            assertApiCode(() -> query.detail(1L, episodeB), "TRADING_EPISODE_NOT_FOUND");
            assertApiCode(() -> query.updateMemo(1L, episodeB, "not allowed"), "TRADING_EPISODE_NOT_FOUND");
            assertApiCode(() -> query.updateEpisodeState(1L, episodeB, true, null),
                "TRADING_EPISODE_NOT_FOUND");
            assertThat(query.detail(2L, episodeB).episode().memo()).isEmpty();
            assertThat(repository.findEpisodeEvents(connectionA, episodeB)).isEmpty();

            var updatedState = query.updateEpisodeState(1L, episodeA, true, true);
            assertThat(updatedState.important()).isTrue();
            assertThat(updatedState.hidden()).isTrue();
            assertThat(repository.findEpisode(connectionA, episodeA)).get().satisfies(episode -> {
                assertThat(episode.important()).isTrue();
                assertThat(episode.hidden()).isTrue();
            });
            query.updateEpisodeState(1L, episodeA, null, false);

            assertThat(query.ledger(1L, fromEpochMs, toEpochMs, 30, null, null, null, null).items())
                .singleElement()
                .satisfies(event -> assertThat(event.amount()).isEqualByComparingTo("10"));
            assertThat(query.ledger(2L, fromEpochMs, toEpochMs, 30, null, null, null, null).items())
                .singleElement()
                .satisfies(event -> assertThat(event.amount()).isEqualByComparingTo("20"));
            assertThat(query.walletTransactions(1L, null, null, 1, 10, null).items())
                .singleElement()
                .satisfies(event -> assertThat(event.amount()).isEqualByComparingTo("30"));
            assertThat(query.walletTransactions(2L, null, null, 1, 10, null).items())
                .singleElement()
                .satisfies(event -> assertThat(event.amount()).isEqualByComparingTo("40"));

            var detailA = query.detail(1L, episodeA);
            var chart = detailA.events().getFirst().charts().get("5m");
            assertThat(chart.marker().executedAtEpochMs()).isEqualTo(fillAtA.toEpochMilli());
            assertThat(chart.candles()).hasSize(240);
            assertThat(chart.candles().getLast().openTimeEpochSeconds())
                .isEqualTo(Instant.parse("2026-01-02T00:00:00Z").getEpochSecond());
            assertThat(chart.candles())
                .allSatisfy(candle -> assertThat(candle.openTimeEpochSeconds())
                    .isLessThanOrEqualTo(fillAtA.getEpochSecond()));
            assertThat(detailA.actions()).singleElement().satisfies(action -> {
                assertThat(action.id()).isEqualTo(
                    episodeA + ":" + action.representativeEventSequence() + "-" + action.representativeEventSequence()
                );
                assertThat(action.type()).isEqualTo("INITIAL_ENTRY");
                assertThat(action.aggregated()).isFalse();
                var actionChart = action.charts().get("5m");
                assertThat(actionChart.candles()).hasSize(241);
                assertThat(actionChart.continuationStartIndex()).isEqualTo(240);
                assertThat(actionChart.continuationStatus())
                    .isEqualTo(TradingJournalResponses.ChartContinuationStatus.OPEN_POSITION_120);
                assertThat(actionChart.finalExitMarker()).isNull();
                assertThat(actionChart.marker().executedAtEpochMs()).isEqualTo(fillAtA.toEpochMilli());
                assertThat(actionChart.candles().getLast().openTimeEpochSeconds())
                    .isEqualTo(Instant.parse("2026-01-02T00:05:00Z").getEpochSecond());
            });

            List<ImportedFill> additionalFillsA = new ArrayList<>();
            additionalFillsA.add(fill(102L, "SELL", "1", fillAtA.plusSeconds(3_600)));
            List<ImportedLedgerEvent> additionalLedgerA = new ArrayList<>();
            Instant firstPagedEpisode = Instant.parse("2026-03-01T01:00:00Z");
            for (int index = 0; index < 22; index++) {
                Instant openedAt = firstPagedEpisode.plusSeconds(index * 86_400L);
                long entryTradeId = 1_000L + index * 2L;
                additionalFillsA.add(fill(entryTradeId, "BUY", "0", openedAt));
                additionalFillsA.add(fill(
                    entryTradeId + 1L, "SELL", index % 2 == 0 ? "5" : "-5", openedAt.plusSeconds(3_600)
                ));
                additionalLedgerA.add(new ImportedLedgerEvent(
                    10_000L + index,
                    index % 2 == 0 ? "FUNDING_FEE" : "TRANSFER",
                    "USDT",
                    index % 2 == 0 ? "BTCUSDT" : "",
                    BigDecimal.ONE,
                    openedAt.toEpochMilli()
                ));
            }
            repository.saveFills(connectionA, additionalFillsA);
            repository.saveLedgerEvents(connectionA, additionalLedgerA);
            repository.replaceEpisodes(
                connectionA,
                new PositionEpisodeReconstructor().reconstruct(repository.findAllFills(connectionA)),
                Map.of()
            );
            repository.saveFills(connectionB, List.of(fill(102L, "SELL", "1", fillAtB.plusSeconds(3_600))));
            repository.replaceEpisodes(
                connectionB,
                new PositionEpisodeReconstructor().reconstruct(repository.findAllFills(connectionB)),
                Map.of()
            );

            var episodePage1 = (TradingJournalResponses.EpisodePage) query.episodes(
                1L, null, null, null, null, 1, null, null, null, null
            );
            var episodePage2 = (TradingJournalResponses.EpisodePage) query.episodes(
                1L, null, null, null, null, 2, 10, null, null, null
            );
            var episodePage3 = (TradingJournalResponses.EpisodePage) query.episodes(
                1L, null, null, null, null, 3, 10, null, null, null
            );
            var episodePage4 = (TradingJournalResponses.EpisodePage) query.episodes(
                1L, null, null, null, null, 4, 10, null, null, null
            );
            assertThat(episodePage1.items()).hasSize(10);
            assertThat(episodePage1.page()).isOne();
            assertThat(episodePage1.size()).isEqualTo(10);
            assertThat(episodePage1.totalItems()).isEqualTo(23);
            assertThat(episodePage1.totalPages()).isEqualTo(3);
            assertThat(episodePage1.hasPrevious()).isFalse();
            assertThat(episodePage1.hasNext()).isTrue();
            assertThat(episodePage1.items()).extracting(TradingJournalResponses.Episode::openedAt)
                .isSortedAccordingTo(Comparator.reverseOrder());
            assertThat(episodePage2.items()).hasSize(10);
            assertThat(episodePage2.hasPrevious()).isTrue();
            assertThat(episodePage2.hasNext()).isTrue();
            assertThat(episodePage1.items().getLast().openedAt())
                .isAfterOrEqualTo(episodePage2.items().getFirst().openedAt());
            assertThat(episodePage3.items()).hasSize(3);
            assertThat(episodePage3.hasPrevious()).isTrue();
            assertThat(episodePage3.hasNext()).isFalse();
            assertThat(episodePage4.items()).isEmpty();
            assertThat(episodePage4.totalItems()).isEqualTo(23);
            assertThat(episodePage1.items()).extracting(TradingJournalResponses.Episode::id)
                .doesNotContain(episodeB);

            var emptyEpisodes = (TradingJournalResponses.EpisodePage) query.episodes(
                1L, null, null, null, null, 1, 10, "ETHUSDT", null, null
            );
            assertThat(emptyEpisodes.items()).isEmpty();
            assertThat(emptyEpisodes.totalItems()).isZero();
            assertThat(emptyEpisodes.totalPages()).isZero();
            var profitableEpisodes = (TradingJournalResponses.EpisodePage) query.episodes(
                1L, null, null, null, null, 1, 100, "BTCUSDT", "BOTH", "PROFIT"
            );
            assertThat(profitableEpisodes.totalItems()).isEqualTo(12);
            var selectedDayEpisodes = (TradingJournalResponses.EpisodePage) query.episodes(
                1L,
                Instant.parse("2026-03-01T00:00:00Z").toEpochMilli(),
                Instant.parse("2026-03-02T00:00:00Z").toEpochMilli(),
                null, null, 1, 10, null, null, null
            );
            assertThat(selectedDayEpisodes.totalItems()).isOne();
            var userBEpisodes = (TradingJournalResponses.EpisodePage) query.episodes(
                2L, null, null, null, null, 1, 10, null, null, null
            );
            assertThat(userBEpisodes.totalItems()).isOne();
            assertThat(userBEpisodes.items()).extracting(TradingJournalResponses.Episode::id)
                .containsExactly(episodeB);

            var ledgerPage = (TradingJournalResponses.LedgerPage) query.ledger(
                1L, null, null, null, null, 1, 10, null
            );
            var ledgerPage2 = (TradingJournalResponses.LedgerPage) query.ledger(
                1L, null, null, null, null, 2, 10, null
            );
            var ledgerPage3 = (TradingJournalResponses.LedgerPage) query.ledger(
                1L, null, null, null, null, 3, 10, null
            );
            var ledgerPage4 = (TradingJournalResponses.LedgerPage) query.ledger(
                1L, null, null, null, null, 4, 10, null
            );
            assertThat(ledgerPage.items()).hasSize(10);
            assertThat(ledgerPage.totalItems()).isEqualTo(23);
            assertThat(ledgerPage.totalPages()).isEqualTo(3);
            assertThat(ledgerPage.items()).extracting(TradingJournalResponses.LedgerEvent::occurredAt)
                .isSortedAccordingTo(Comparator.reverseOrder());
            assertThat(ledgerPage2.items()).hasSize(10);
            assertThat(ledgerPage2.hasPrevious()).isTrue();
            assertThat(ledgerPage2.hasNext()).isTrue();
            assertThat(ledgerPage3.items()).hasSize(3);
            assertThat(ledgerPage3.hasPrevious()).isTrue();
            assertThat(ledgerPage3.hasNext()).isFalse();
            assertThat(ledgerPage4.items()).isEmpty();
            assertThat(ledgerPage4.totalItems()).isEqualTo(23);
            var fundingPage = (TradingJournalResponses.LedgerPage) query.ledger(
                1L, null, null, null, null, 1, 100, "FUNDING_FEE"
            );
            assertThat(fundingPage.totalItems()).isEqualTo(11);
            var emptyLedger = (TradingJournalResponses.LedgerPage) query.ledger(
                1L, null, null, null, null, 1, 10, "OTHER"
            );
            assertThat(emptyLedger.items()).isEmpty();
            assertThat(emptyLedger.totalItems()).isZero();
            assertThat(emptyLedger.totalPages()).isZero();
            var selectedDayLedger = (TradingJournalResponses.LedgerPage) query.ledger(
                1L,
                Instant.parse("2026-03-01T00:00:00Z").toEpochMilli(),
                Instant.parse("2026-03-02T00:00:00Z").toEpochMilli(),
                null, null, 1, 10, null
            );
            assertThat(selectedDayLedger.totalItems()).isOne();
            var userBLedger = (TradingJournalResponses.LedgerPage) query.ledger(
                2L, null, null, null, null, 1, 10, null
            );
            assertThat(userBLedger.totalItems()).isOne();
            assertThat(userBLedger.items()).singleElement()
                .satisfies(event -> assertThat(event.amount()).isEqualByComparingTo("20"));
        } finally {
            flyway.clean();
        }
    }

    @Test
    void activeBinanceAccountCanBelongToOnlyOneUserAndDisconnectReleasesIt() throws Exception {
        String schema = "trading_journal_identity_it_" + UUID.randomUUID().toString().replace("-", "");
        Flyway flyway = Flyway.configure()
            .dataSource(required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD"))
            .schemas(schema)
            .defaultSchema(schema)
            .locations("classpath:db/migration")
            .cleanDisabled(false)
            .load();
        try {
            flyway.migrate();
            JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
            ));
            jdbc.update("""
                insert into user_account (
                    id, google_sub, email, email_verified, nickname, name, status, role,
                    last_login_at, created_at, updated_at
                ) values
                    (1, 'identity-a', 'identity-a@example.com', true, 'identity-a', 'A', 'ACTIVE', 'USER',
                        now(), now(), now()),
                    (2, 'identity-b', 'identity-b@example.com', true, 'identity-b', 'B', 'ACTIVE', 'USER',
                        now(), now(), now())
                """);
            TradingJournalRepository repository = new TradingJournalRepository(jdbc);
            long first = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4},
                "first-key", "SgsR"
            );
            assertThatThrownBy(() -> repository.upsertConnection(
                2L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4},
                "first-key", "SgsR"
            )).isInstanceOf(DuplicateKeyException.class);
            assertThatThrownBy(() -> repository.upsertConnection(
                2L, new byte[] {5}, new byte[] {6}, new byte[] {7}, new byte[] {8},
                "different-key", "SgsR"
            )).isInstanceOf(DuplicateKeyException.class);
            assertThat(repository.upsertConnection(
                1L, new byte[] {5}, new byte[] {6}, new byte[] {7}, new byte[] {8},
                "replacement-key", "SgsR"
            )).isEqualTo(first);

            jdbc.update("update trading_exchange_connection set binance_account_alias = null where id = ?", first);
            assertThat(repository.findUnidentifiedActiveConnections(2L)).singleElement()
                .satisfies(connection -> assertThat(connection.id()).isEqualTo(first));
            repository.identifyActiveConnection(first, "replacement-key", "SgsR");
            assertThatThrownBy(() -> repository.upsertConnection(
                2L, new byte[] {5}, new byte[] {6}, new byte[] {7}, new byte[] {8},
                "different-key", "SgsR"
            )).isInstanceOf(DuplicateKeyException.class);

            repository.disableConnection(1L);
            assertThat(jdbc.queryForObject(
                "select binance_account_alias from trading_exchange_connection where id = ?",
                String.class, first
            )).isNull();
            UUID lateJob = UUID.randomUUID();
            Instant from = Instant.parse("2026-01-01T00:00:00Z");
            Instant to = Instant.parse("2026-01-02T00:00:00Z");
            repository.createJob(lateJob, first, "INCREMENTAL", from, to);
            repository.completeJob(lateJob, first, "FREE", 3, from, to);
            assertThat(jdbc.queryForObject(
                "select status from trading_exchange_connection where id = ?", String.class, first
            )).isEqualTo("DISABLED");
            assertThat(repository.upsertConnection(
                2L, new byte[] {5}, new byte[] {6}, new byte[] {7}, new byte[] {8},
                "different-key", "SgsR"
            )).isPositive();
        } finally {
            flyway.clean();
        }
    }

    private long saveOpenEpisode(
        TradingJournalRepository repository,
        long connectionId,
        long tradeId,
        Instant executedAt
    ) {
        ImportedFill fill = new ImportedFill(
            tradeId, tradeId + 1000, "BTCUSDT", "BUY", "BOTH", new BigDecimal("60000"),
            new BigDecimal("0.01"), new BigDecimal("600"), new BigDecimal("0.1"), "USDT",
            BigDecimal.ZERO, executedAt.toEpochMilli(), false
        );
        repository.saveFills(connectionId, List.of(fill));
        var drafts = new PositionEpisodeReconstructor().reconstruct(repository.findAllFills(connectionId));
        repository.replaceEpisodes(connectionId, drafts, Map.of());
        return repository.findEpisodes(
            connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
            "BTCUSDT", "BOTH", null, 10
        ).getFirst().id();
    }

    private ImportedFill fill(long tradeId, String side, String realizedPnl, Instant executedAt) {
        return new ImportedFill(
            tradeId, tradeId + 100_000L, "BTCUSDT", side, "BOTH", new BigDecimal("60000"),
            new BigDecimal("0.01"), new BigDecimal("600"), BigDecimal.ZERO, "USDT",
            new BigDecimal(realizedPnl), executedAt.toEpochMilli(), false
        );
    }

    private void assertApiCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String code) {
        assertThatThrownBy(callable)
            .isInstanceOfSatisfying(TradingJournalApiException.class,
                exception -> assertThat(exception.getCode()).isEqualTo(code));
    }

    private String schemaUrl(String url, String schema) {
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        );
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }
}
