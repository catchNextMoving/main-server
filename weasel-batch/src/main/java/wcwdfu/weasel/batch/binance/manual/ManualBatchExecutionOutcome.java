package wcwdfu.weasel.batch.binance.manual;

import java.util.stream.Collectors;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

public final class ManualBatchExecutionOutcome {

    private ManualBatchExecutionOutcome() {
    }

    public static boolean completedWithWarnings(JobExecution execution) {
        if (execution.getStatus() != BatchStatus.COMPLETED) return false;
        return execution.getStepExecutions().stream()
            .map(step -> step.getExecutionContext())
            .anyMatch(context -> BinanceBatchObservationContract.warningMetrics().stream()
                .map(context::get)
                .anyMatch(value -> value instanceof Number number && number.longValue() > 0));
    }

    public static String errorMessage(JobExecution execution) {
        return execution.getFailureExceptions().stream()
            .map(Throwable::getMessage)
            .filter(message -> message != null && !message.isBlank())
            .collect(Collectors.joining(" | "));
    }
}
