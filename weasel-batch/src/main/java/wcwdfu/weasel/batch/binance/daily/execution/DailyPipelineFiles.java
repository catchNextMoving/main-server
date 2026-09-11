package wcwdfu.weasel.batch.binance.daily.execution;

import java.util.List;

record DailyPipelineFiles(
    List<Long> marketDataFileIds,
    List<String> symbols
) {
}
