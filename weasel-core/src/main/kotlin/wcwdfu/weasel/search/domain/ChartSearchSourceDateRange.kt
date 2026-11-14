package wcwdfu.weasel.search.domain

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import java.time.Instant

@JsonIgnoreProperties(ignoreUnknown = false)
@kotlin.jvm.JvmRecord
data class ChartSearchSourceDateRange(
    @get:JsonProperty("start_time") @param:JsonProperty("start_time") val startTime: Instant?,
    @get:JsonProperty("end_time") @param:JsonProperty("end_time") val endTime: Instant?
)
