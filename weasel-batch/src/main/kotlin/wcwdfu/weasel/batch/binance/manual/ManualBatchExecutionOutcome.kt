package wcwdfu.weasel.batch.binance.manual

import org.springframework.batch.core.BatchStatus
import org.springframework.batch.core.job.JobExecution
import org.springframework.batch.core.step.StepExecution
import org.springframework.batch.infrastructure.item.ExecutionContext
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

object ManualBatchExecutionOutcome {
    fun completedWithWarnings(execution: JobExecution): Boolean {
        if (execution.getStatus() != BatchStatus.COMPLETED) return false
        return execution.getStepExecutions().stream()
            .map<ExecutionContext> { step: StepExecution -> step.getExecutionContext() }
            .anyMatch { context: ExecutionContext ->
                BinanceBatchObservationContract.warningMetrics().stream()
                    .map<Any?> { key: String -> context.get(key) }
                    .anyMatch { value: Any? -> value is Number && value.toLong() > 0 }
            }
    }

    fun errorMessage(execution: JobExecution): String? {
        return execution.failureExceptions.mapNotNull { it.message?.takeUnless(String::isBlank) }.joinToString(" | ")
    }
}
