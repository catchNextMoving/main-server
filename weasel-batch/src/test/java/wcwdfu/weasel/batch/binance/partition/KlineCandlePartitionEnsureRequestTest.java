package wcwdfu.weasel.batch.binance.partition;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class KlineCandlePartitionEnsureRequestTest {

    @Test
    void fromShouldParseTargetMonth() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("target-month", "2026-05");

        KlineCandlePartitionEnsureRequest request = KlineCandlePartitionEnsureRequest.from(environment);

        assertThat(request.startMonth()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(request.endMonth()).isEqualTo(YearMonth.of(2026, 5));
    }
}
