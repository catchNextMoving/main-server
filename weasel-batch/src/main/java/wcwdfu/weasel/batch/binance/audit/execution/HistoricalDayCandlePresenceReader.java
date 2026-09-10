package wcwdfu.weasel.batch.binance.audit.execution;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Repository
@RequiredArgsConstructor
public class HistoricalDayCandlePresenceReader {

    private static final String FIND_PRESENT_SYMBOLS_SQL = """
        select distinct symbol.market_type, symbol.symbol
        from kline_candle candle
        join market_symbol symbol on symbol.id = candle.market_symbol_id
        where symbol.exchange = 'BINANCE'
          and symbol.market_type in ('SPOT', 'USD_M_FUTURES')
          and candle.interval_code = '1d'
          and candle.open_time >= ?
          and candle.open_time < ?
        """;

    private final JdbcTemplate jdbcTemplate;

    public Set<HistoricalSymbolKey> findPresentSymbols(LocalDate targetDay) {
        Timestamp start = Timestamp.from(targetDay.atStartOfDay().toInstant(ZoneOffset.UTC));
        Timestamp end = Timestamp.from(targetDay.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        return jdbcTemplate.query(
            FIND_PRESENT_SYMBOLS_SQL,
            (resultSet, rowNumber) -> new HistoricalSymbolKey(
                MarketType.valueOf(resultSet.getString("market_type")),
                resultSet.getString("symbol")
            ),
            start,
            end
        ).stream().collect(Collectors.toUnmodifiableSet());
    }
}
