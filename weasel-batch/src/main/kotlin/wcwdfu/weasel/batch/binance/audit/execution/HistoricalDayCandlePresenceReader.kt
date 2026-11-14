package wcwdfu.weasel.batch.binance.audit.execution

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.stream.Collectors

@Repository
class HistoricalDayCandlePresenceReader(
    private val jdbcTemplate: JdbcTemplate
) {

    fun findPresentSymbols(targetDay: LocalDate): MutableSet<HistoricalSymbolKey> {
        val start = Timestamp.from(targetDay.atStartOfDay().toInstant(ZoneOffset.UTC))
        val end = Timestamp.from(targetDay.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC))
        return jdbcTemplate.query<HistoricalSymbolKey>(
            FIND_PRESENT_SYMBOLS_SQL,
            RowMapper { resultSet: ResultSet?, rowNumber: Int ->
                HistoricalSymbolKey(
                    MarketType.valueOf(resultSet!!.getString("market_type")),
                    resultSet.getString("symbol")
                )
            },
            start,
            end
        ).stream().collect(Collectors.toUnmodifiableSet())
    }

    companion object {
        private val FIND_PRESENT_SYMBOLS_SQL: String = """select distinct symbol.market_type, symbol.symbol
from kline_candle candle
join market_symbol symbol on symbol.id = candle.market_symbol_id
where symbol.exchange = 'BINANCE'
  and symbol.market_type in ('SPOT', 'USD_M_FUTURES')
  and candle.interval_code = '1d'
  and candle.open_time >= ?
  and candle.open_time < ?"""
    }
}
