package wcwdfu.weasel.admin.batch.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.repository.dao.DefaultExecutionContextSerializer;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Component
public class BatchExecutionContextMetricReader {

    private static final Logger log = LoggerFactory.getLogger(BatchExecutionContextMetricReader.class);
    private final DefaultExecutionContextSerializer serializer = new DefaultExecutionContextSerializer();

    public MetricReadResult read(long stepExecutionId, String serializedContext) {
        if (serializedContext == null || serializedContext.isBlank()) return MetricReadResult.available(Map.of());
        try {
            Map<String, Object> context = serializer.deserialize(
                new ByteArrayInputStream(serializedContext.getBytes(StandardCharsets.UTF_8))
            );
            Map<String, Object> metrics = new LinkedHashMap<>();
            context.forEach((key, value) -> {
                if (BinanceBatchObservationContract.publicMetrics().contains(key) && isPublicValue(value)) {
                    metrics.put(key, value);
                }
            });
            return MetricReadResult.available(Map.copyOf(metrics));
        } catch (RuntimeException | IOException exception) {
            log.warn(
                "Failed to deserialize Spring Batch step execution context. stepExecutionId={}",
                stepExecutionId,
                exception
            );
            return MetricReadResult.unavailable(BinanceBatchObservationContract.METRICS_UNREADABLE_ERROR);
        }
    }

    private boolean isPublicValue(Object value) {
        return value instanceof Number || value instanceof String || value instanceof Boolean;
    }

    public record MetricReadResult(
        Map<String, Object> metrics,
        boolean available,
        String errorCode
    ) {
        private static MetricReadResult available(Map<String, Object> metrics) {
            return new MetricReadResult(metrics, true, null);
        }

        private static MetricReadResult unavailable(String errorCode) {
            return new MetricReadResult(Map.of(), false, errorCode);
        }
    }
}
