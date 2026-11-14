package wcwdfu.weasel.batch.binance.recovery.job

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.springframework.batch.core.BatchStatus
import org.springframework.batch.core.job.JobExecution
import org.springframework.batch.core.job.JobInstance
import org.springframework.batch.core.job.parameters.JobParameters
import org.springframework.batch.core.job.parameters.JobParametersBuilder
import org.springframework.batch.core.step.StepExecution
import org.springframework.batch.infrastructure.item.ExecutionContext
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

class ManualMonthlyRecoveryExecutionListenerTest {
    private val service: ManualBatchRequestService? =
        Mockito.mock<ManualBatchRequestService>(ManualBatchRequestService::class.java)
    private val listener = ManualMonthlyRecoveryExecutionListener(service!!)

    @Test
    fun successfulExecutionUpdatesRequestLifecycle() {
        val execution = execution("runHistoricalMonthRecoveryJob", "41")
        org.mockito.kotlin.whenever(execution.getStatus()).thenReturn(BatchStatus.COMPLETED)

        listener.beforeJob(execution)
        listener.afterJob(execution)

        Mockito.verify<ManualBatchRequestService>(service).markRunning(41L)
        Mockito.verify<ManualBatchRequestService>(service).complete(41L, BatchStatus.COMPLETED, false, "")
    }

    @ParameterizedTest
    @ValueSource(strings = ["failedTaskCount", "sourceIncompleteTaskCount"])
    fun isolatedTaskProblemsCompleteWithWarnings(metric: String) {
        val execution = execution("runHistoricalMonthRecoveryJob", "41")
        val step: StepExecution = Mockito.mock<StepExecution>(StepExecution::class.java)
        val context = ExecutionContext()
        context.putInt(metric, 1)
        org.mockito.kotlin.whenever(step.getExecutionContext()).thenReturn(context)
        org.mockito.kotlin.whenever(execution.getStepExecutions())
            .thenReturn(java.util.Set.of<StepExecution>(step))
        org.mockito.kotlin.whenever(execution.getStatus()).thenReturn(BatchStatus.COMPLETED)

        listener.afterJob(execution)

        Mockito.verify<ManualBatchRequestService>(service).complete(41L, BatchStatus.COMPLETED, true, "")
    }

    @Test
    fun fatalFailureIsRecorded() {
        val execution = execution("runHistoricalMonthRecoveryJob", "41")
        org.mockito.kotlin.whenever(execution.getStatus()).thenReturn(BatchStatus.FAILED)
        org.mockito.kotlin.whenever(execution.getFailureExceptions()).thenReturn(
            java.util.List.of<Throwable>(
                IllegalStateException("archive unavailable")
            )
        )

        listener.afterJob(execution)

        Mockito.verify<ManualBatchRequestService>(service)
            .complete(41L, BatchStatus.FAILED, false, "archive unavailable")
    }

    @Test
    fun failuresWithoutMessagesDoNotPreventRequestCompletion() {
        val execution = execution("runHistoricalMonthRecoveryJob", "41")
        org.mockito.kotlin.whenever(execution.status).thenReturn(BatchStatus.FAILED)
        org.mockito.kotlin.whenever(execution.failureExceptions).thenReturn(
            listOf(RuntimeException(), IllegalStateException("  "), IllegalStateException("archive unavailable"))
        )

        listener.afterJob(execution)

        Mockito.verify(requireNotNull(service)).complete(41L, BatchStatus.FAILED, false, "archive unavailable")
    }

    @Test
    fun cliRecoveryAndDailyJobsDoNotUpdateMonthlyRequestLifecycle() {
        for (execution in java.util.List.of<JobExecution>(
            execution("runHistoricalMonthRecoveryJob", null), execution("runManualDailyMarketDataPipelineJob", "41")
        )) {
            listener.beforeJob(execution)
            listener.afterJob(execution)
        }
        Mockito.verifyNoInteractions(service)
    }

    private fun execution(jobName: String?, requestId: String?): JobExecution {
        val execution: JobExecution = Mockito.mock<JobExecution>(JobExecution::class.java)
        val instance: JobInstance = Mockito.mock<JobInstance>(JobInstance::class.java)
        org.mockito.kotlin.whenever(instance.getJobName()).thenReturn(jobName)
        org.mockito.kotlin.whenever(execution.getJobInstance()).thenReturn(instance)
        val builder = JobParametersBuilder()
        if (requestId != null) builder.addString(BinanceBatchObservationContract.MANUAL_REQUEST_ID, requestId)
        org.mockito.kotlin.whenever(execution.getJobParameters()).thenReturn(builder.toJobParameters())
        org.mockito.kotlin.whenever(execution.getStepExecutions())
            .thenReturn(mutableSetOf<StepExecution>())
        org.mockito.kotlin.whenever(execution.getFailureExceptions())
            .thenReturn(mutableListOf<Throwable>())
        return execution
    }
}
