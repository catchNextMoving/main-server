package wcwdfu.weasel.batch.binance.ingestion;

import java.time.LocalDate;
import java.time.YearMonth;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class KlineCandlePartitionManager {

    private static final Logger log = LoggerFactory.getLogger(KlineCandlePartitionManager.class);

    private final JdbcTemplate jdbcTemplate;

    public KlineCandlePartitionManager(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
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
        LocalDate from = yearMonth.atDay(1);
        LocalDate to = yearMonth.plusMonths(1).atDay(1);

        jdbcTemplate.execute("""
            create table if not exists %s
            partition of kline_candle
            for values from ('%s') to ('%s')
            """.formatted(partitionName, from, to));
    }
}
