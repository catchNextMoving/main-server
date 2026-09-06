package wcwdfu.weasel.batch.binance.ingestion;

import java.time.YearMonth;
import java.time.LocalDate;
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class KlineCandlePartitionManager {

    private static final Logger log = LoggerFactory.getLogger(KlineCandlePartitionManager.class);

    private final JdbcTemplate jdbcTemplate;

    public int ensureDailyDerivedPartitions(LocalDate start, LocalDate endExclusive) {
        LocalDate yearStart = CalendarCandlePeriod.YEAR.start(start);
        LocalDate weekStart = CalendarCandlePeriod.WEEK.start(start);
        LocalDate firstOpen = yearStart.isBefore(weekStart) ? yearStart : weekStart;
        return ensureMonthlyPartitions(YearMonth.from(firstOpen), YearMonth.from(endExclusive));
    }

    public int ensureMonthlyPartitions(YearMonth startMonth, YearMonth endMonth) {
        if (startMonth.isAfter(endMonth)) {
            throw new IllegalArgumentException("start-month must be earlier than or equal to end-month.");
        }

        int ensuredMonthCount = 0;
        YearMonth current = startMonth;
        while (!current.isAfter(endMonth)) {
            ensureMonthlyPartition(current);
            ensuredMonthCount++;
            current = current.plusMonths(1);
        }
        log.info(
            "Completed kline candle partition preparation. startMonth={}, endMonth={}, ensuredMonthCount={}",
            startMonth,
            endMonth,
            ensuredMonthCount
        );
        return ensuredMonthCount;
    }

    public void ensureMonthlyPartition(YearMonth yearMonth) {
        String partitionName = "kline_candle_%04d_%02d".formatted(yearMonth.getYear(), yearMonth.getMonthValue());
        String from = kstMonthStart(yearMonth);
        String to = kstMonthStart(yearMonth.plusMonths(1));

        jdbcTemplate.execute("""
            create table if not exists %s
            partition of kline_candle
            for values from ('%s') to ('%s')
            """.formatted(partitionName, from, to));
    }

    private String kstMonthStart(YearMonth yearMonth) {
        return "%04d-%02d-01 00:00:00+09".formatted(yearMonth.getYear(), yearMonth.getMonthValue());
    }
}
