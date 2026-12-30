package wcwdfu.weasel.search.domain

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude

@JsonIgnoreProperties(ignoreUnknown = false)
class ChartSearchSourceChart(
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val sourceType: String?,
    assetClass: String?,
    val instrumentName: String?,
    val symbol: String?,
    val exchange: String?,
    val interval: String?,
    val dateRange: ChartSearchSourceDateRange?,
    val instrumentType: String?,
    val productForm: String?,
    val chartType: String?,
    val confidence: Double?,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val visibleTimeTicks: MutableList<String>?,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val dateRangeIsInferred: Boolean?
) {
    override fun equals(other: Any?): Boolean = this === other || other is ChartSearchSourceChart && this.sourceType == other.sourceType && this.assetClass == other.assetClass && this.instrumentName == other.instrumentName && this.symbol == other.symbol && this.exchange == other.exchange && this.interval == other.interval && this.dateRange == other.dateRange && this.instrumentType == other.instrumentType && this.productForm == other.productForm && this.chartType == other.chartType && this.confidence == other.confidence && this.visibleTimeTicks == other.visibleTimeTicks && this.dateRangeIsInferred == other.dateRangeIsInferred

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(sourceType)
        result = 31 * result + java.util.Objects.hashCode(assetClass)
        result = 31 * result + java.util.Objects.hashCode(instrumentName)
        result = 31 * result + java.util.Objects.hashCode(symbol)
        result = 31 * result + java.util.Objects.hashCode(exchange)
        result = 31 * result + java.util.Objects.hashCode(interval)
        result = 31 * result + java.util.Objects.hashCode(dateRange)
        result = 31 * result + java.util.Objects.hashCode(instrumentType)
        result = 31 * result + java.util.Objects.hashCode(productForm)
        result = 31 * result + java.util.Objects.hashCode(chartType)
        result = 31 * result + java.util.Objects.hashCode(confidence)
        result = 31 * result + java.util.Objects.hashCode(visibleTimeTicks)
        result = 31 * result + java.util.Objects.hashCode(dateRangeIsInferred)
        return result
    }

    constructor(
        sourceType: String?,
        assetClass: String?,
        instrumentName: String?,
        symbol: String?,
        exchange: String?,
        interval: String?,
        dateRange: ChartSearchSourceDateRange?,
        instrumentType: String?,
        chartType: String?,
        confidence: Double?,
        visibleTimeTicks: MutableList<String>?,
        dateRangeIsInferred: Boolean?
    ) : this(
        sourceType,
        assetClass,
        instrumentName,
        symbol,
        exchange,
        interval,
        dateRange,
        instrumentType,
        null,
        chartType,
        confidence,
        visibleTimeTicks,
        dateRangeIsInferred
    )

    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val assetClass: String?

    init {
        var assetClass = assetClass
        assetClass = normalizeAssetClass(assetClass)
        this.assetClass = assetClass
    }

    companion object {
        private fun normalizeAssetClass(assetClass: String?): String? {
            return if (assetClass != null && "stock".equals(assetClass.trim { it <= ' ' }, ignoreCase = true))
                "equity"
            else
                assetClass
        }
    }
}
