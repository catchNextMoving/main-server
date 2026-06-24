package wcwdfu.weasel.batch.binance.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class KlineCandleAggregationRequestTest {

    @Test
    void fromShouldParseTargetMonth() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("target-month", "2026-05");

        KlineCandleAggregationRequest request = KlineCandleAggregationRequest.from(environment);

        assertThat(request.startMonth()).isEqualTo(YearMonth.of(2026, 5));
        assertThat(request.endMonth()).isEqualTo(YearMonth.of(2026, 5));
    }
}
