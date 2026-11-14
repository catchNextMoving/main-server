package wcwdfu.weasel.batch.binance.partition

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import java.time.YearMonth

@kotlin.jvm.JvmRecord
data class KlineCandlePartitionEnsureRequest(
    val startMonth: YearMonth?,
    val endMonth: YearMonth?
) {
    companion object {
        fun from(environment: Environment): KlineCandlePartitionEnsureRequest {
            val targetMonth: YearMonth? = getOptionalYearMonth(environment, "target-month")
            var startMonth: YearMonth? = getOptionalYearMonth(environment, "start-month")
            var endMonth: YearMonth? = getOptionalYearMonth(environment, "end-month")
            require(!(targetMonth != null && (startMonth != null || endMonth != null))) { "target-month cannot be combined with start-month/end-month." }
            if (targetMonth != null) {
                startMonth = targetMonth
                endMonth = targetMonth
            }
            require(!(startMonth == null || endMonth == null)) { "target-month or start-month/end-month must be provided." }

            val request = KlineCandlePartitionEnsureRequest(
                startMonth,
                endMonth
            )
            require(!request.startMonth!!.isAfter(request.endMonth)) { "start-month must be earlier than or equal to end-month." }
            return request
        }

        private fun getOptionalYearMonth(environment: Environment, key: String?): YearMonth? {
            val value = BinanceJobProperties.get(environment, key!!)
            if (value == null || value.isJavaBlank()) return null
            return YearMonth.parse(value.trim { it <= ' ' })
        }
    }
}
