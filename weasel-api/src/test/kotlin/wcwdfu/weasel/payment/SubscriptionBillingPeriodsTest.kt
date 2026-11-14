package wcwdfu.weasel.payment

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.payment.service.SubscriptionBillingPeriods
import java.time.Instant

class SubscriptionBillingPeriodsTest {
    @Test
    fun nextMonthlyPeriodEndKeepsBillingAnchorDay() {
        val periodStart = Instant.parse("2026-06-09T00:00:00Z")

        Assertions.assertThat(SubscriptionBillingPeriods.anchorDay(periodStart)).isEqualTo(9)
        Assertions.assertThat(SubscriptionBillingPeriods.nextMonthlyPeriodEnd(periodStart, 9))
            .isEqualTo(Instant.parse("2026-07-09T00:00:00Z"))
    }

    @Test
    fun nextMonthlyPeriodEndClampsShortMonthAndReturnsToOriginalAnchor() {
        val januaryStart = Instant.parse("2026-01-30T03:00:00Z")
        val februaryEnd = SubscriptionBillingPeriods.nextMonthlyPeriodEnd(januaryStart, 30)

        Assertions.assertThat(februaryEnd).isEqualTo(Instant.parse("2026-02-28T03:00:00Z"))
        Assertions.assertThat(SubscriptionBillingPeriods.nextMonthlyPeriodEnd(februaryEnd!!, 30))
            .isEqualTo(Instant.parse("2026-03-30T03:00:00Z"))
    }
}
