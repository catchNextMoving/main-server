package wcwdfu.weasel.batch.binance.catalog.persistence

import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleReasonCode
import java.time.Instant

@kotlin.jvm.JvmRecord
data class BinanceSymbolLifecycleEventCandidate(
    val symbolId: Long?,
    val eventType: DailyMarketDataSymbolLifecycleEventType?,
    val occurredAt: Instant?,
    val reasonCode: DailyMarketDataSymbolLifecycleReasonCode?
)
