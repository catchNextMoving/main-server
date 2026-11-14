package wcwdfu.weasel.search.domain

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonInclude

@JsonIgnoreProperties(ignoreUnknown = false)
class ChartSearchInputPattern(
    assetClass: String?,
    val market: String?,
    val symbol: String?,
    val exchange: String?,
    val timeframe: String?,
    val instrumentType: String?,
    val productForm: String?,
    val dataProvider: String?,
    val pointCount: Int?,
    val extractionConfidence: Double?,
    val extractionMethod: String?,
    val points: MutableList<Any?>?,
    @param:JsonInclude(
        JsonInclude.Include.NON_NULL
    ) val sourceChart: ChartSearchSourceChart?
) {
    override fun equals(other: Any?): Boolean = this === other || other is ChartSearchInputPattern && this.assetClass == other.assetClass && this.market == other.market && this.symbol == other.symbol && this.exchange == other.exchange && this.timeframe == other.timeframe && this.instrumentType == other.instrumentType && this.productForm == other.productForm && this.dataProvider == other.dataProvider && this.pointCount == other.pointCount && this.extractionConfidence == other.extractionConfidence && this.extractionMethod == other.extractionMethod && this.points == other.points && this.sourceChart == other.sourceChart

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(assetClass)
        result = 31 * result + java.util.Objects.hashCode(market)
        result = 31 * result + java.util.Objects.hashCode(symbol)
        result = 31 * result + java.util.Objects.hashCode(exchange)
        result = 31 * result + java.util.Objects.hashCode(timeframe)
        result = 31 * result + java.util.Objects.hashCode(instrumentType)
        result = 31 * result + java.util.Objects.hashCode(productForm)
        result = 31 * result + java.util.Objects.hashCode(dataProvider)
        result = 31 * result + java.util.Objects.hashCode(pointCount)
        result = 31 * result + java.util.Objects.hashCode(extractionConfidence)
        result = 31 * result + java.util.Objects.hashCode(extractionMethod)
        result = 31 * result + java.util.Objects.hashCode(points)
        result = 31 * result + java.util.Objects.hashCode(sourceChart)
        return result
    }

    constructor(
        assetClass: String?,
        market: String?,
        symbol: String?,
        exchange: String?,
        timeframe: String?,
        instrumentType: String?,
        dataProvider: String?,
        pointCount: Int?,
        extractionConfidence: Double?,
        extractionMethod: String?,
        points: MutableList<Any?>?
    ) : this(
        assetClass,
        market,
        symbol,
        exchange,
        timeframe,
        instrumentType,
        null,
        dataProvider,
        pointCount,
        extractionConfidence,
        extractionMethod,
        points,
        null
    )

    constructor(
        assetClass: String?,
        market: String?,
        symbol: String?,
        exchange: String?,
        timeframe: String?,
        instrumentType: String?,
        dataProvider: String?,
        pointCount: Int?,
        extractionConfidence: Double?,
        extractionMethod: String?,
        points: MutableList<Any?>?,
        sourceChart: ChartSearchSourceChart?
    ) : this(
        assetClass,
        market,
        symbol,
        exchange,
        timeframe,
        instrumentType,
        null,
        dataProvider,
        pointCount,
        extractionConfidence,
        extractionMethod,
        points,
        sourceChart
    )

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
