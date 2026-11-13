package wcwdfu.weasel.search.infra

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

@JsonIgnoreProperties(ignoreUnknown = false)
class CandidateListingDto(
    val listingId: String?,
    val symbol: String?,
    val displayName: String?,
    assetClass: String?,
    val exchange: String?,
    val marketType: String?,
    val instrumentType: String?,
    val productForm: String?,
    val dataProvider: String?,
    val currency: String?
) {
    override fun equals(other: Any?): Boolean = this === other || other is CandidateListingDto && this.listingId == other.listingId && this.symbol == other.symbol && this.displayName == other.displayName && this.assetClass == other.assetClass && this.exchange == other.exchange && this.marketType == other.marketType && this.instrumentType == other.instrumentType && this.productForm == other.productForm && this.dataProvider == other.dataProvider && this.currency == other.currency

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(listingId)
        result = 31 * result + java.util.Objects.hashCode(symbol)
        result = 31 * result + java.util.Objects.hashCode(displayName)
        result = 31 * result + java.util.Objects.hashCode(assetClass)
        result = 31 * result + java.util.Objects.hashCode(exchange)
        result = 31 * result + java.util.Objects.hashCode(marketType)
        result = 31 * result + java.util.Objects.hashCode(instrumentType)
        result = 31 * result + java.util.Objects.hashCode(productForm)
        result = 31 * result + java.util.Objects.hashCode(dataProvider)
        result = 31 * result + java.util.Objects.hashCode(currency)
        return result
    }

    val assetClass: String?

    init {
        var assetClass = assetClass
        assetClass = if (assetClass != null && "stock".equals(assetClass.trim { it <= ' ' }, ignoreCase = true))
            "equity"
        else
            assetClass
        this.assetClass = assetClass
    }
}
