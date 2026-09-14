package wcwdfu.weasel.batch.search.feature.generation;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class ChartWindowFeatureSymbolWriter {
    private final ChartWindowFeatureWriter writer;
    @Value("${binance.feature.skip-empty-deletes:false}")
    private boolean skipEmptyDeletes;

    // Invoked through a separate bean so the transaction spans every range in this symbol/month.
    @Transactional
    public long replaceAll(List<ChartWindowFeatureReplacement> replacements) {
        long affected = 0;
        for (ChartWindowFeatureReplacement replacement : replacements) {
            if (skipEmptyDeletes && replacement.knownEmpty()) {
                affected += writer.writeAll(replacement.windowSize(), replacement.rows());
                continue;
            }
            affected += writer.replaceAll(replacement.windowSize(), replacement.marketSymbolId(),
                replacement.interval(), replacement.featureVersion(), replacement.targetRange(), replacement.rows());
        }
        return affected;
    }
}
