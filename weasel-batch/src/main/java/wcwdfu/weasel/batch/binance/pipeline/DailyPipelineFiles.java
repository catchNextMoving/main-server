package wcwdfu.weasel.batch.binance.pipeline;

import java.util.List;

record DailyPipelineFiles(
    List<Long> marketDataFileIds,
    List<String> symbols
) {
}
