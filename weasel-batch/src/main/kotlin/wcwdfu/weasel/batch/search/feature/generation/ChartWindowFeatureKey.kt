package wcwdfu.weasel.batch.search.feature.generation

import java.time.Instant

@kotlin.jvm.JvmRecord
data class ChartWindowFeatureKey(val windowStartTime: Instant?, val windowEndTime: Instant?)
