package wcwdfu.weasel.batch.binance.audit;

import java.time.LocalDate;
import java.util.List;

public record HistoricalDayAuditResult(
    LocalDate targetDay,
    List<HistoricalDayAuditMarketResult> markets
) {

    public int archiveCatalogSymbolCount() {
        return markets.stream().mapToInt(HistoricalDayAuditMarketResult::archiveCatalogSymbolCount).sum();
    }

    public int archiveAvailableSymbolCount() {
        return markets.stream().mapToInt(HistoricalDayAuditMarketResult::archiveAvailableSymbolCount).sum();
    }

    public int databasePresentSymbolCount() {
        return markets.stream().mapToInt(HistoricalDayAuditMarketResult::databasePresentSymbolCount).sum();
    }

    public int missingSymbolCount() {
        return markets.stream().mapToInt(HistoricalDayAuditMarketResult::missingSymbolCount).sum();
    }
}
