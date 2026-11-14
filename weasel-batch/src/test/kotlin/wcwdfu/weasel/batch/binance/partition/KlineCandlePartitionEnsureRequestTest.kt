package wcwdfu.weasel.batch.binance.partition

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import java.time.YearMonth

class KlineCandlePartitionEnsureRequestTest {
    @Test
    fun fromShouldParseTargetMonth() {
        val environment = MockEnvironment()
            .withProperty("target-month", "2026-05")

        val request = KlineCandlePartitionEnsureRequest.from(environment)

        Assertions.assertThat(request.startMonth).isEqualTo(YearMonth.of(2026, 5))
        Assertions.assertThat(request.endMonth).isEqualTo(YearMonth.of(2026, 5))
    }
}
