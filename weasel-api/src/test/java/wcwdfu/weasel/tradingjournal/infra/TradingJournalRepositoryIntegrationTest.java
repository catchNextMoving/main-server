package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;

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
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.DownloadWindow;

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
