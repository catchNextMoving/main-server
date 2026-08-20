package wcwdfu.weasel.batch.binance.audit;

import wcwdfu.weasel.market.symbol.domain.MarketType;

public record HistoricalDayAuditMarketResult(
    MarketType marketType,
    int archiveCatalogSymbolCount,
    int archiveAvailableSymbolCount,
    int databasePresentSymbolCount,
    int missingSymbolCount
) {
}
