package wcwdfu.weasel.batch.binance.ingestion;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class KlineCandlePartitionManager {

    private final JdbcTemplate jdbcTemplate;

    public KlineCandlePartitionManager(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void ensureMonthlyPartitions(List<ParsedKlineCandle> candles) {
        candles.stream()
            .map(candle -> YearMonth.from(candle.openTime().atZone(ZoneOffset.UTC)))
            .distinct()
            .forEach(this::ensureMonthlyPartition);
    }

    private void ensureMonthlyPartition(YearMonth yearMonth) {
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
