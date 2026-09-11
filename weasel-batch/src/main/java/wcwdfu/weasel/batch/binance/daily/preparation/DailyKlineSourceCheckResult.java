package wcwdfu.weasel.batch.binance.daily.preparation;

import java.util.List;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;

public record DailyKlineSourceCheckResult(
    Long runId,
    DailyMarketDataRunStatus status,
    int sourceCheckAttemptCount,
    int sourceDelayWarningAttempts,
    int sourceStaleAttempts,
    int expectedFileCount,
    int readyFileCount,
    int missingFileCount,
    int checkErrorFileCount,
    List<String> missingFiles,
    List<String> checkErrorFiles
) {
}
