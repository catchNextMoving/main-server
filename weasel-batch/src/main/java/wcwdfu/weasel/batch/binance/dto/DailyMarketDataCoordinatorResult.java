package wcwdfu.weasel.batch.binance.dto;

import java.time.LocalDate;
import java.util.List;

public record DailyMarketDataCoordinatorResult(
    int plannedRunCount,
    int completedRunCount,
    int waitingRunCount,
    int staleRunCount,
    int failedRunCount,
    int retryExhaustedRunCount,
    List<LocalDate> targetDays
) {
}
