package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeActionAggregator;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService;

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
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "fingerprint"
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
            ImportedLedgerEvent funding = new ImportedLedgerEvent(
                302, "FUNDING_FEE", "USDT", "BTCUSDT", new BigDecimal("-0.25"), 1_700_000_000_789L
            );
            assertThat(repository.saveLedgerEvents(connectionId, List.of(transfer, funding))).isEqualTo(2);
            assertThat(repository.saveLedgerEvents(connectionId, List.of(transfer, funding))).isZero();
            assertThat(repository.findLedgerEvents(
                connectionId, repository.maxLedgerEventId(connectionId), null, null, null, null,
                "FUTURES_WALLET_TRANSFER", 10
            )).singleElement().satisfies(event -> {
                assertThat(event.incomeType()).isEqualTo("TRANSFER");
                assertThat(event.amount()).isEqualByComparingTo("500");
            });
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
                .satisfies(day -> assertThat(day.transfer()).isEqualByComparingTo("500"));

            UUID jobId = UUID.randomUUID();
            Instant from = Instant.parse("2025-09-20T00:00:00Z");
            Instant to = Instant.parse("2026-09-20T00:00:00Z");
            repository.createJob(jobId, connectionId, "INITIAL", from, to);
            repository.createDownloadWindows(jobId, List.of(
                new DownloadWindow("TRADE", from, to),
                new DownloadWindow("INCOME", from, to)
            ));
            assertThat(repository.findActiveJobId(connectionId)).contains(jobId);
            assertThat(repository.findDownloadWindows(jobId)).extracting(
                TradingJournalRepository.DownloadWindowRecord::kind
            ).containsExactly("TRADE", "INCOME");

            PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();
            var drafts = reconstructor.reconstruct(repository.findAllFills(connectionId));
            repository.replaceEpisodes(connectionId, drafts, Map.of());
            long episodeId = repository.findEpisodes(
                connectionId, repository.maxEpisodeId(connectionId), null, null, null, null,
                "BTCUSDT", "BOTH", null, 10
            ).getFirst().id();
            repository.updateMemo(connectionId, episodeId, "preserve me");
            repository.replaceEpisodes(connectionId, drafts, Map.of());

            var rebuilt = repository.findEpisode(connectionId, episodeId).orElseThrow();
            assertThat(rebuilt.id()).isEqualTo(episodeId);
            assertThat(rebuilt.memo()).isEqualTo("preserve me");
            assertThat(rebuilt.entryQuantity()).isEqualByComparingTo("0.01");
            assertThat(rebuilt.averageEntryPrice()).isEqualByComparingTo("60000.123456789012345678");
            assertThat(rebuilt.averageExitPrice()).isNull();
            assertThat(rebuilt.fillCount()).isOne();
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
                        (1, 'sub-a', 'a@example.com', true, 'journal-a', 'User A', 'ACTIVE', 'USER',
                            now(), now(), now()),
                        (2, 'sub-b', 'b@example.com', true, 'journal-b', 'User B', 'ACTIVE', 'USER',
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
                repository, new ObjectMapper(), new PositionEpisodeActionAggregator()
            );
            long connectionA = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "fingerprint-a"
            );
            long replacedConnectionA = repository.upsertConnection(
                1L, new byte[] {5}, new byte[] {6}, new byte[] {7}, new byte[] {8}, "fingerprint-a-updated"
            );
            long connectionB = repository.upsertConnection(
                2L, new byte[] {9}, new byte[] {10}, new byte[] {11}, new byte[] {12}, "fingerprint-b"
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

            assertThat(query.episodes(1L, fromEpochMs, toEpochMs, 30, null, null, null, null).items())
                .extracting(episode -> episode.id())
                .containsExactly(episodeA);
            assertThat(query.episodes(2L, fromEpochMs, toEpochMs, 30, null, null, null, null).items())
                .extracting(episode -> episode.id())
                .containsExactly(episodeB);
            assertApiCode(() -> query.detail(1L, episodeB), "TRADING_EPISODE_NOT_FOUND");
            assertApiCode(() -> query.updateMemo(1L, episodeB, "not allowed"), "TRADING_EPISODE_NOT_FOUND");
            assertThat(query.detail(2L, episodeB).episode().memo()).isEmpty();
            assertThat(repository.findEpisodeEvents(connectionA, episodeB)).isEmpty();

            assertThat(query.ledger(1L, fromEpochMs, toEpochMs, 30, null, null).items())
                .singleElement()
                .satisfies(event -> assertThat(event.amount()).isEqualByComparingTo("10"));
            assertThat(query.ledger(2L, fromEpochMs, toEpochMs, 30, null, null).items())
                .singleElement()
                .satisfies(event -> assertThat(event.amount()).isEqualByComparingTo("20"));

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
                assertThat(action.charts().get("5m").candles()).hasSize(240);
                assertThat(action.charts().get("5m").marker().executedAtEpochMs())
                    .isEqualTo(fillAtA.toEpochMilli());
            });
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
