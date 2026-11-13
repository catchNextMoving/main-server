package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.batch.core.repository.dao.DefaultExecutionContextSerializer
import org.springframework.stereotype.Component
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.StandardCharsets

@Component
class BatchExecutionContextMetricReader {
    private val serializer = DefaultExecutionContextSerializer()

    fun read(stepExecutionId: Long, serializedContext: String?): MetricReadResult {
        if (serializedContext == null || serializedContext.isJavaBlank()) return MetricReadResult.Companion.available(java.util.Map.of<String, Any?>())
        try {
            val context = serializer.deserialize(
                ByteArrayInputStream(serializedContext.toByteArray(StandardCharsets.UTF_8))
            )
            val metrics: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
            context.forEach { (key: String?, value: Any?) ->
                if (BinanceBatchObservationContract.publicMetrics().contains(key) && isPublicValue(value)) {
                    metrics.put(key!!, value)
                }
            }
            return MetricReadResult.Companion.available(java.util.Map.copyOf<String, Any?>(metrics))
        } catch (exception: RuntimeException) {
            log.warn(
                "Failed to deserialize Spring Batch step execution context. stepExecutionId={}",
                stepExecutionId,
                exception
            )
            return MetricReadResult.Companion.unavailable(BinanceBatchObservationContract.METRICS_UNREADABLE_ERROR)
        } catch (exception: IOException) {
            log.warn(
                "Failed to deserialize Spring Batch step execution context. stepExecutionId={}",
                stepExecutionId,
                exception
            )
            return MetricReadResult.Companion.unavailable(BinanceBatchObservationContract.METRICS_UNREADABLE_ERROR)
        }
    }

    private fun isPublicValue(value: Any?): Boolean { return value is Number || value is String || value is Boolean }

    @kotlin.jvm.JvmRecord
    data class MetricReadResult(
        val metrics: MutableMap<String, Any?>?,
        val available: Boolean,
        val errorCode: String?
    ) {
        companion object {
            fun available(metrics: MutableMap<String, Any?>?): MetricReadResult {
                return MetricReadResult(metrics, true, null)
            }

            fun unavailable(errorCode: String?): MetricReadResult {
                return MetricReadResult(java.util.Map.of<String, Any?>(), false, errorCode)
            }
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(BatchExecutionContextMetricReader::class.java)
    }
}
