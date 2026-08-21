package wcwdfu.weasel.batch.binance.recovery;

import java.util.List;

public record HistoricalMonthRecoveryManifest(
    List<Long> taskIds,
    int catalogSymbolCount,
    int monthSourceSymbolCount,
    int createdTaskCount,
    int existingTaskCount,
    int sourceIncompleteTaskCount
) {
}
