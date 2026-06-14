package wcwdfu.weasel.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.payment.service.SubscriptionBillingPeriods;

class SubscriptionBillingPeriodsTest {

    @Test
    void nextMonthlyPeriodEndKeepsBillingAnchorDay() {
        Instant periodStart = Instant.parse("2026-06-09T00:00:00Z");

        assertThat(SubscriptionBillingPeriods.anchorDay(periodStart)).isEqualTo(9);
        assertThat(SubscriptionBillingPeriods.nextMonthlyPeriodEnd(periodStart, 9))
            .isEqualTo(Instant.parse("2026-07-09T00:00:00Z"));
    }

    @Test
    void nextMonthlyPeriodEndClampsShortMonthAndReturnsToOriginalAnchor() {
        Instant januaryStart = Instant.parse("2026-01-30T03:00:00Z");
        Instant februaryEnd = SubscriptionBillingPeriods.nextMonthlyPeriodEnd(januaryStart, 30);

        assertThat(februaryEnd).isEqualTo(Instant.parse("2026-02-28T03:00:00Z"));
        assertThat(SubscriptionBillingPeriods.nextMonthlyPeriodEnd(februaryEnd, 30))
            .isEqualTo(Instant.parse("2026-03-30T03:00:00Z"));
    }
}
