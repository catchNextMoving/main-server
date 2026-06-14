package wcwdfu.weasel.payment.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

public final class SubscriptionBillingPeriods {

    private static final ZoneId BILLING_ZONE = ZoneId.of("Asia/Seoul");

    private SubscriptionBillingPeriods() {
    }

    public static int anchorDay(Instant periodStart) {
        return periodStart.atZone(BILLING_ZONE).getDayOfMonth();
    }

    public static Instant nextMonthlyPeriodEnd(Instant periodStart, int billingAnchorDay) {
        ZonedDateTime start = periodStart.atZone(BILLING_ZONE);
        LocalDate nextMonth = start.toLocalDate().plusMonths(1);
        int billingDay = Math.min(billingAnchorDay, nextMonth.lengthOfMonth());
        LocalDate billingDate = nextMonth.withDayOfMonth(billingDay);
        LocalDateTime billingDateTime = LocalDateTime.of(billingDate, start.toLocalTime());
        return billingDateTime.atZone(BILLING_ZONE).toInstant();
    }
}
