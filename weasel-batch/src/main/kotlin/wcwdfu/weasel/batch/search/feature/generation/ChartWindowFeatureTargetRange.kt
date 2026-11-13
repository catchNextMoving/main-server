package wcwdfu.weasel.batch.search.feature.generation

import java.time.Instant

@kotlin.jvm.JvmRecord
data class ChartWindowFeatureTargetRange(
    val startTime: Instant?,
    val endTime: Instant?,
    val requestEndTime: Instant?,
    val includeLeadingOverlap: Boolean
)
