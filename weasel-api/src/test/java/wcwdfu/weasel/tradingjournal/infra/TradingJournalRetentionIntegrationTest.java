package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.domain.TradingJournalFillRetentionPolicy;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.tradingjournal.service.TradingJournalRetentionService;

@Tag("medium")
class TradingJournalRetentionIntegrationTest {

    @Test
    void combinedLedgerAndWalletCapsAreExactAndUserScoped() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionA = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a"
            );
            long connectionB = repository.upsertConnection(
                2L, new byte[] {5}, new byte[] {6}, new byte[] {7}, new byte[] {8}, "b"
            );
            Instant cutoff = Instant.parse("2025-09-21T00:00:00Z");
            jdbc.update("""
                insert into trading_ledger_event (
                    connection_id, exchange_transaction_id, event_type, income_type, asset,
                    amount, occurred_at_epoch_ms, occurred_at, created_at
                )
                select ?, value, 'OTHER', 'TEST', 'USDT', 1, value,
                       timestamptz '2026-01-01T00:00:00Z' + value * interval '1 millisecond', now()
                from generate_series(1, 50001) value
                """, connectionA);
            jdbc.update("""
                insert into trading_wallet_transaction (
                    connection_id, direction, exchange_record_id, asset, amount, withdrawal_fee,
                    network, status_original, status_normalized, tx_id, occurred_at, completed_at,
                    created_at, updated_at
                )
                select ?, 'DEPOSIT', 'wallet-' || value, 'USDT', 1, null,
                       'ETH', '1', 'COMPLETED', 'tx-' || value,
                       timestamptz '2026-02-01T00:00:00Z' + value * interval '1 millisecond', null,
                       now(), now()
                from generate_series(1, 50000) value
                """, connectionA);
            jdbc.update("""
                insert into trading_wallet_transaction (
                    connection_id, direction, exchange_record_id, asset, amount, status_original,
                    status_normalized, occurred_at, created_at, updated_at
                ) values (?, 'DEPOSIT', 'old', 'USDT', 1, '1', 'COMPLETED',
                          timestamptz '2025-01-01T00:00:00Z', now(), now()),
                         (?, 'DEPOSIT', 'other-user', 'USDT', 1, '1', 'COMPLETED',
                          timestamptz '2026-01-01T00:00:00Z', now(), now())
                """, connectionA, connectionB);

            repository.pruneFinancialEvents(connectionA, cutoff, 100_000);
            assertThat(financialCount(jdbc, connectionA)).isEqualTo(100_000);
            assertThat(walletCount(jdbc, connectionB)).isOne();
            assertThat(jdbc.queryForObject("""
                select count(*) from trading_wallet_transaction
                where connection_id = ? and exchange_record_id = 'old'
                """, Integer.class, connectionA)).isZero();

            repository.pruneFinancialEvents(connectionA, cutoff, 15_000);
            assertThat(financialCount(jdbc, connectionA)).isEqualTo(15_000);
            assertThat(walletCount(jdbc, connectionB)).isOne();

            List<String> columns = jdbc.queryForList("""
                select column_name from information_schema.columns
                where table_schema = current_schema() and table_name = 'trading_wallet_transaction'
                """, String.class);
            assertThat(columns).doesNotContain("address", "address_tag");
        });
    }

    @Test
    void fillPruneAndEpisodeRebuildRollBackTogetherThenKeepWholeRecentEpisodes() throws Exception {
        withSchema((jdbc, repository) -> {
            long connectionId = repository.upsertConnection(
                1L, new byte[] {1}, new byte[] {2}, new byte[] {3}, new byte[] {4}, "a"
            );
            saveRoundTrip(repository, connectionId, 10L, Instant.parse("2026-01-01T00:00:00Z"));
            saveRoundTrip(repository, connectionId, 20L, Instant.parse("2026-02-01T00:00:00Z"));
            saveRoundTrip(repository, connectionId, 30L, Instant.parse("2026-03-01T00:00:00Z"));
            PositionEpisodeReconstructor reconstructor = new PositionEpisodeReconstructor();
            repository.replaceEpisodes(connectionId, reconstructor.reconstruct(repository.findAllFills(connectionId)), Map.of());
            assertThat(fillCount(jdbc, connectionId)).isEqualTo(6);
            assertThat(episodeCount(jdbc, connectionId)).isEqualTo(3);

            DriverManagerDataSource dataSource = (DriverManagerDataSource) jdbc.getDataSource();
            TransactionTemplate transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
            TradingJournalRepository failing = new TradingJournalRepository(jdbc) {
                @Override
                public void replaceEpisodes(
                    long ignoredConnectionId,
                    List<PositionEpisodeReconstructor.EpisodeDraft> ignoredEpisodes,
                    Map<Integer, BigDecimal> ignoredFunding
                ) {
                    throw new IllegalStateException("forced rebuild failure");
                }
            };
            JournalPolicy policy = new JournalPolicy(JournalTier.FREE, 1, 4, 15_000);
            TradingJournalRetentionService failingService = retentionService(failing, reconstructor);

            assertThatThrownBy(() -> transactions.executeWithoutResult(ignored ->
                failingService.applyAndRebuild(connectionId, policy, Instant.parse("2026-09-21T00:00:00Z"))
            )).isInstanceOf(IllegalStateException.class);
            assertThat(fillCount(jdbc, connectionId)).isEqualTo(6);
            assertThat(episodeCount(jdbc, connectionId)).isEqualTo(3);

            TradingJournalRetentionService service = retentionService(repository, reconstructor);
            transactions.executeWithoutResult(ignored ->
                service.applyAndRebuild(connectionId, policy, Instant.parse("2026-09-21T00:00:00Z"))
            );
            assertThat(fillCount(jdbc, connectionId)).isEqualTo(4);
            assertThat(episodeCount(jdbc, connectionId)).isEqualTo(2);
        });
    }

    private TradingJournalRetentionService retentionService(
        TradingJournalRepository repository,
        PositionEpisodeReconstructor reconstructor
    ) {
        return new TradingJournalRetentionService(
            repository, reconstructor, new TradingJournalFillRetentionPolicy(),
            new TradingJournalPolicyService(repository, Clock.systemUTC())
        );
    }

    private void saveRoundTrip(
        TradingJournalRepository repository,
        long connectionId,
        long firstTradeId,
        Instant openedAt
    ) {
        repository.saveFills(connectionId, List.of(
            fill(firstTradeId, "BUY", BigDecimal.ZERO, openedAt),
            fill(firstTradeId + 1, "SELL", BigDecimal.ONE, openedAt.plusSeconds(60))
        ));
    }

    private ImportedFill fill(long tradeId, String side, BigDecimal realizedPnl, Instant at) {
        return new ImportedFill(
            tradeId, tradeId + 100_000, "BTCUSDT", side, "BOTH", new BigDecimal("100"),
            BigDecimal.ONE, new BigDecimal("100"), BigDecimal.ZERO, "USDT", realizedPnl,
            at.toEpochMilli(), false
        );
    }

    private int financialCount(JdbcTemplate jdbc, long connectionId) {
        return jdbc.queryForObject("""
            select (select count(*) from trading_ledger_event where connection_id = ?)
                 + (select count(*) from trading_wallet_transaction where connection_id = ?)
            """, Integer.class, connectionId, connectionId);
    }

    private int walletCount(JdbcTemplate jdbc, long connectionId) {
        return jdbc.queryForObject(
            "select count(*) from trading_wallet_transaction where connection_id = ?",
            Integer.class,
            connectionId
        );
    }

    private int fillCount(JdbcTemplate jdbc, long connectionId) {
        return jdbc.queryForObject(
            "select count(*) from trading_fill where connection_id = ?", Integer.class, connectionId
        );
    }

    private int episodeCount(JdbcTemplate jdbc, long connectionId) {
        return jdbc.queryForObject(
            "select count(*) from trading_position_episode where connection_id = ?", Integer.class, connectionId
        );
    }

    private void withSchema(Scenario scenario) throws Exception {
        String schema = "trading_retention_it_" + UUID.randomUUID().toString().replace("-", "");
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
            }
            DriverManagerDataSource dataSource = new DriverManagerDataSource(
                schemaUrl(required("TEST_DB_URL"), schema),
                required("TEST_DB_USERNAME"),
                required("TEST_DB_PASSWORD")
            );
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            scenario.run(jdbc, new TradingJournalRepository(jdbc));
        } finally {
            flyway.clean();
        }
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(
            required("TEST_DB_URL"), required("TEST_DB_USERNAME"), required("TEST_DB_PASSWORD")
        );
    }

    private String schemaUrl(String url, String schema) {
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required.");
        return value;
    }

    @FunctionalInterface
    private interface Scenario {
        void run(JdbcTemplate jdbc, TradingJournalRepository repository) throws Exception;
    }
}
