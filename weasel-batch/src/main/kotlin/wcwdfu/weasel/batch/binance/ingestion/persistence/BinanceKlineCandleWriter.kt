package wcwdfu.weasel.batch.binance.ingestion.persistence

import org.springframework.jdbc.core.BatchPreparedStatementSetter
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle
import wcwdfu.weasel.batch.jdbc.JdbcBatchResults
import java.sql.PreparedStatement
import java.sql.SQLException
import java.sql.Timestamp
import java.time.Instant

@Component
class BinanceKlineCandleWriter(
    private val jdbcTemplate: JdbcTemplate
) {

    @Transactional
    fun upsertAll(
        marketSymbolId: Long?,
        interval: String?,
        sourceFileId: Long?,
        candles: MutableList<ParsedKlineCandle>
    ): Int {
        if (candles.isEmpty()) return 0

        val results = jdbcTemplate.batchUpdate(
            """insert into kline_candle (
    market_symbol_id,
    interval_code,
    open_time,
    close_time,
    source_open_time,
    source_close_time,
    source_time_unit,
    open_price,
    high_price,
    low_price,
    close_price,
    volume,
    quote_asset_volume,
    trade_count,
    taker_buy_base_volume,
    taker_buy_quote_volume,
    source_file_id,
    created_at,
    updated_at
) values (
    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, current_timestamp, current_timestamp
)
on conflict (market_symbol_id, interval_code, open_time)
do update set
    close_time = excluded.close_time,
    source_open_time = excluded.source_open_time,
    source_close_time = excluded.source_close_time,
    source_time_unit = excluded.source_time_unit,
    open_price = excluded.open_price,
    high_price = excluded.high_price,
    low_price = excluded.low_price,
    close_price = excluded.close_price,
    volume = excluded.volume,
    quote_asset_volume = excluded.quote_asset_volume,
    trade_count = excluded.trade_count,
    taker_buy_base_volume = excluded.taker_buy_base_volume,
    taker_buy_quote_volume = excluded.taker_buy_quote_volume,
    source_file_id = excluded.source_file_id,
    updated_at = current_timestamp""", object : BatchPreparedStatementSetter {
                @kotlin.Throws(SQLException::class)
                override fun setValues(ps: PreparedStatement, i: Int) {
                    val candle = candles.get(i)
                    ps.setLong(1, requireNotNull(marketSymbolId))
                    ps.setString(2, interval)
                    ps.setTimestamp(3, Timestamp.from(candle.openTime))
                    ps.setTimestamp(4, Timestamp.from(candle.closeTime))
                    ps.setLong(5, candle.sourceOpenTime)
                    ps.setLong(6, candle.sourceCloseTime)
                    ps.setString(7, candle.sourceTimeUnit!!.name)
                    ps.setBigDecimal(8, candle.openPrice)
                    ps.setBigDecimal(9, candle.highPrice)
                    ps.setBigDecimal(10, candle.lowPrice)
                    ps.setBigDecimal(11, candle.closePrice)
                    ps.setBigDecimal(12, candle.volume)
                    ps.setBigDecimal(13, candle.quoteAssetVolume)
                    ps.setObject(14, candle.tradeCount)
                    ps.setBigDecimal(15, candle.takerBuyBaseVolume)
                    ps.setBigDecimal(16, candle.takerBuyQuoteVolume)
                    ps.setObject(17, sourceFileId)
                }

                override fun getBatchSize(): Int { return candles.size }
            })

        return JdbcBatchResults.countSingleRowUpserts(results)
    }

    fun countBySourceFileId(sourceFileId: Long?, periodStart: Instant, periodEnd: Instant): Int {
        val count = jdbcTemplate.queryForObject<Int>(
            "select count(*) from kline_candle where source_file_id = ? and open_time >= ? and open_time < ?",
            Int::class.java,
            sourceFileId,
            Timestamp.from(periodStart),
            Timestamp.from(periodEnd)
        )
        return if (count == null) 0 else count
    }
}
