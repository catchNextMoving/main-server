package wcwdfu.weasel.batch.binance.audit

import java.time.LocalDate

@kotlin.jvm.JvmRecord
data class HistoricalDayAuditResult(
    val targetDay: LocalDate?,
    val markets: MutableList<HistoricalDayAuditMarketResult>?
) {
    fun archiveCatalogSymbolCount(): Int {
        return markets!!.stream().mapToInt(HistoricalDayAuditMarketResult::archiveCatalogSymbolCount).sum()
    }

    fun archiveAvailableSymbolCount(): Int {
        return markets!!.stream().mapToInt(HistoricalDayAuditMarketResult::archiveAvailableSymbolCount).sum()
    }

    fun databasePresentSymbolCount(): Int {
        return markets!!.stream().mapToInt(HistoricalDayAuditMarketResult::databasePresentSymbolCount).sum()
    }

    fun missingSymbolCount(): Int {
        return markets!!.stream().mapToInt(HistoricalDayAuditMarketResult::missingSymbolCount).sum()
    }
}
