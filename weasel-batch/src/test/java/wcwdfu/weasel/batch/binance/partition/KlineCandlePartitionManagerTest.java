package wcwdfu.weasel.batch.binance.partition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

class KlineCandlePartitionManagerTest {

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final KlineCandlePartitionManager manager = new KlineCandlePartitionManager(jdbcTemplate);

    @Test
    void ensureMonthlyPartitionShouldUseKstPartitionBounds() {
        manager.ensureMonthlyPartition(YearMonth.of(2026, 5));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).execute(sqlCaptor.capture());

        assertThat(sqlCaptor.getValue())
            .contains("kline_candle_2026_05")
            .contains("from ('2026-05-01 00:00:00+09')")
            .contains("to ('2026-06-01 00:00:00+09')");
    }
}
