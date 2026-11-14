package wcwdfu.weasel.payment.service

import kotlin.math.min
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

object SubscriptionBillingPeriods {
    private val BILLING_ZONE: ZoneId = ZoneId.of("Asia/Seoul")

    fun anchorDay(periodStart: Instant): Int { return periodStart.atZone(BILLING_ZONE).getDayOfMonth() }

    fun nextMonthlyPeriodEnd(periodStart: Instant, billingAnchorDay: Int): Instant? {
        val start = periodStart.atZone(BILLING_ZONE)
        val nextMonth = start.toLocalDate().plusMonths(1)
        val billingDay: Int = min(billingAnchorDay, nextMonth.lengthOfMonth())
        val billingDate = nextMonth.withDayOfMonth(billingDay)
        val billingDateTime = LocalDateTime.of(billingDate, start.toLocalTime())
        return billingDateTime.atZone(BILLING_ZONE).toInstant()
    }
}
