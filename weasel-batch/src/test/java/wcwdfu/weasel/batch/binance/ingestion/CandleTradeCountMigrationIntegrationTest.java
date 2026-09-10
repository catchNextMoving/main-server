package wcwdfu.weasel.batch.binance.ingestion;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle;
import wcwdfu.weasel.batch.binance.ingestion.persistence.BinanceKlineCandleWriter;
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit;

@Tag("medium")
class CandleTradeCountMigrationIntegrationTest {

    private Connection connection;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(System.getenv("DB_LOCAL_URL"),
            System.getenv("DB_LOCAL_USERNAME"), System.getenv("DB_LOCAL_PASSWORD"));
        connection.setAutoCommit(false);
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        String schema = "trade_count_test_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("create schema " + schema);
        jdbc.execute("set local search_path to " + schema);
        migrate("V2__create_market_data_tables.sql");
        jdbc.execute("""
            create table january_candles partition of kline_candle
            for values from ('2025-01-01T00:00:00Z') to ('2025-02-01T00:00:00Z')
            """);
        jdbc.execute("create table other_candles partition of kline_candle default");
        jdbc.update("""
            insert into market_symbol (id, exchange, market_type, symbol, quote_asset, status, created_at, updated_at)
            values (1, 'BINANCE', 'SPOT', 'BTCUSDT', 'USDT', 'TRADING', now(), now())
            """);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection == null) return;
        try {
            connection.rollback();
        } finally {
            connection.close();
        }
    }

    @Test
    void transfersLegacyCountsAcrossPartitionsAndPreservesExistingBigintZeroAndNull() throws Exception {
        addLegacyCandle("2025-01-01T00:00:00Z", Integer.MAX_VALUE);
        addLegacyCandle("2025-01-02T00:00:00Z", 123);
        addLegacyCandle("2025-01-03T00:00:00Z", 456);
        addLegacyCandle("2025-02-01T00:00:00Z", null);
        addLegacyCandle("2025-02-02T00:00:00Z", 0);
        addLegacyCandle("2025-02-03T00:00:00Z", null);
        migrate("V35__add_calendar_candle_intervals.sql");
        setTradeCount("2025-01-02T00:00:00Z", 3_000_000_000L);
        setTradeCount("2025-01-03T00:00:00Z", 0L);
        setTradeCount("2025-02-03T00:00:00Z", 4_000_000_000L);
        var before = jdbc.queryForList("""
            select open_time, coalesce(trade_count, legacy_trade_count)::bigint as trade_count,
                   close_price, created_at, updated_at
            from kline_candle order by open_time
            """);

        migrate("V36__consolidate_candle_trade_count.sql");

        assertThat(jdbc.queryForList("""
            select open_time, trade_count, close_price, created_at, updated_at
            from kline_candle order by open_time
            """)).isEqualTo(before);
        assertThat(jdbc.queryForList("select trade_count from kline_candle order by open_time", Long.class))
            .containsExactly(2_147_483_647L, 3_000_000_000L, 0L, null, 0L, 4_000_000_000L);
        assertThat(jdbc.queryForObject("""
            select count(*) from information_schema.columns
            where table_schema = current_schema() and column_name = 'legacy_trade_count'
            """, Integer.class)).isZero();
        assertThat(jdbc.queryForList("""
            select data_type from information_schema.columns
            where table_schema = current_schema() and column_name = 'trade_count'
            order by table_name
            """, String.class)).containsExactly("bigint", "bigint", "bigint");
    }

    @Test
    void insertsAndUpdatesBigintCountsAfterMigratingAnEmptyTable() throws Exception {
        migrate("V35__add_calendar_candle_intervals.sql");
        migrate("V36__consolidate_candle_trade_count.sql");
        var writer = new BinanceKlineCandleWriter(jdbc);

        assertThat(writer.upsertAll(1L, "1d", null, List.of(parsedCandle(3_000_000_000L)))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select trade_count from kline_candle", Long.class))
            .isEqualTo(3_000_000_000L);
        assertThat(writer.upsertAll(1L, "1d", null, List.of(parsedCandle(4_000_000_000L)))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select trade_count from kline_candle", Long.class))
            .isEqualTo(4_000_000_000L);
        assertThat(jdbc.queryForObject("select count(*) from kline_candle", Integer.class)).isEqualTo(1);
    }

    private void addLegacyCandle(String openTime, Integer count) {
        Instant open = Instant.parse(openTime);
        Instant close = open.plusSeconds(86400).minusMillis(1);
        jdbc.update("""
            insert into kline_candle (
                market_symbol_id, interval_code, open_time, close_time, source_open_time, source_close_time,
                source_time_unit, open_price, high_price, low_price, close_price, volume,
                trade_count, created_at, updated_at
            ) values (1, '1d', ?, ?, ?, ?, 'MILLISECONDS', 10, 20, 5, 15, 100, ?, now(), now())
            """, Timestamp.from(open), Timestamp.from(close), open.toEpochMilli(), close.toEpochMilli(), count);
    }

    private void setTradeCount(String openTime, long count) {
        jdbc.update("update kline_candle set trade_count = ? where open_time = ?",
            count, Timestamp.from(Instant.parse(openTime)));
    }

    private ParsedKlineCandle parsedCandle(long count) {
        Instant open = Instant.parse("2025-01-01T00:00:00Z");
        Instant close = open.plusSeconds(86400).minusMillis(1);
        return new ParsedKlineCandle(open, close, open.toEpochMilli(), close.toEpochMilli(),
            SourceTimeUnit.MILLISECONDS, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
            BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, count, BigDecimal.ONE, BigDecimal.TEN);
    }

    private void migrate(String name) throws Exception {
        ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/" + name));
    }
}
