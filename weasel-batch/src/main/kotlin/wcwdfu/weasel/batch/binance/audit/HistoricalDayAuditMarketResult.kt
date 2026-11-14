package wcwdfu.weasel.batch.binance.audit

import wcwdfu.weasel.market.symbol.domain.MarketType

@kotlin.jvm.JvmRecord
data class HistoricalDayAuditMarketResult(
    val marketType: MarketType?,
    val archiveCatalogSymbolCount: Int,
    val archiveAvailableSymbolCount: Int,
    val databasePresentSymbolCount: Int,
    val missingSymbolCount: Int
)
