package wcwdfu.weasel.batch.binance.partition

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod
import java.time.LocalDate
import java.time.YearMonth

@Component
class KlineCandlePartitionManager(
    private val jdbcTemplate: JdbcTemplate
) {

    fun ensureDailyDerivedPartitions(start: LocalDate?, endExclusive: LocalDate): Int {
        val yearStart = CalendarCandlePeriod.YEAR.start(start!!)
        val weekStart = CalendarCandlePeriod.WEEK.start(start)
        val firstOpen = if (yearStart.isBefore(weekStart)) yearStart else weekStart
        return ensureMonthlyPartitions(YearMonth.from(firstOpen), YearMonth.from(endExclusive))
    }

    fun ensureMonthlyPartitions(startMonth: YearMonth, endMonth: YearMonth?): Int {
        require(!startMonth.isAfter(endMonth)) { "start-month must be earlier than or equal to end-month." }

        var ensuredMonthCount = 0
        var current = startMonth
        while (!current.isAfter(endMonth)) {
            ensureMonthlyPartition(current)
            ensuredMonthCount++
            current = current.plusMonths(1)
        }
        log.info(
            "Completed kline candle partition preparation. startMonth={}, endMonth={}, ensuredMonthCount={}",
            startMonth,
            endMonth,
            ensuredMonthCount
        )
        return ensuredMonthCount
    }

    fun ensureMonthlyPartition(yearMonth: YearMonth) {
        val partitionName: String? = "kline_candle_%04d_%02d".format(yearMonth.getYear(), yearMonth.getMonthValue())
        val from = kstMonthStart(yearMonth)
        val to = kstMonthStart(yearMonth.plusMonths(1))

        jdbcTemplate.execute(
            """create table if not exists %s
partition of kline_candle
for values from ('%s') to ('%s')""".format(partitionName, from, to)
        )
    }

    private fun kstMonthStart(yearMonth: YearMonth): String? {
        return "%04d-%02d-01 00:00:00+09".format(yearMonth.getYear(), yearMonth.getMonthValue())
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(KlineCandlePartitionManager::class.java) }
}
