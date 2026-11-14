package wcwdfu.weasel.batch.binance.daily.job

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.batch.core.BatchStatus
import org.springframework.batch.core.job.JobExecution
import org.springframework.batch.core.job.JobInstance
import org.springframework.batch.core.job.parameters.JobParameters
import org.springframework.batch.core.step.StepExecution
import org.springframework.batch.infrastructure.item.ExecutionContext
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchTriggerType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class ManualDailyBatchExecutionListenerTest {
    private val auditService: DailyBatchExecutionAuditService? =
        Mockito.mock<DailyBatchExecutionAuditService>(DailyBatchExecutionAuditService::class.java)
    private val requestService: ManualBatchRequestService =
        Mockito.mock<ManualBatchRequestService>(ManualBatchRequestService::class.java)
    private val requestFactory: ManualDailyBatchRequestFactory =
        Mockito.mock<ManualDailyBatchRequestFactory>(ManualDailyBatchRequestFactory::class.java)
    private val now: Instant = Instant.parse("2026-08-28T03:00:00Z")
    private val listener = ManualDailyBatchExecutionListener(
        auditService!!,
        requestService,
        requestFactory,
        Clock.fixed(now, ZoneOffset.UTC)
    )

    @Test
    fun initialAuditFailureStillCompletesManualRequestAsFailed() {
        val requestId = 1L
        val executionId = 10L
        val execution = execution(requestId, executionId)
        val manualRequest: DailyMarketDataManualRequest? = Mockito.mock<DailyMarketDataManualRequest>(
            DailyMarketDataManualRequest::class.java
        )
        val coordinatorRequest: DailyMarketDataCoordinatorRequest =
            Mockito.mock<DailyMarketDataCoordinatorRequest>(DailyMarketDataCoordinatorRequest::class.java)
        val pipelineRequest: DailyMarketDataPipelineRequest =
            Mockito.mock<DailyMarketDataPipelineRequest>(DailyMarketDataPipelineRequest::class.java)
        val sourceCheckRequest: DailyKlineSourceCheckRequest =
            Mockito.mock<DailyKlineSourceCheckRequest>(DailyKlineSourceCheckRequest::class.java)
        val startFailure: RuntimeException = IllegalStateException("Named parameter statuses is missing.")
        val completionFailure: RuntimeException = IllegalStateException("Batch execution audit not found.")
        org.mockito.kotlin.whenever(requestService.require(requestId)).thenReturn(manualRequest)
        org.mockito.kotlin.whenever(requestFactory.coordinatorRequest(requestId))
            .thenReturn(coordinatorRequest)
        org.mockito.kotlin.whenever(coordinatorRequest.pipelineRequest).thenReturn(pipelineRequest)
        org.mockito.kotlin.whenever(pipelineRequest.sourceCheckRequest).thenReturn(sourceCheckRequest)
        org.mockito.kotlin.whenever(sourceCheckRequest.scopeKey()).thenReturn("BINANCE:ALL")
        Mockito.doThrow(startFailure).`when`<DailyBatchExecutionAuditService?>(auditService).start(
            org.mockito.kotlin.eq(executionId),
            org.mockito.kotlin.eq("BINANCE:ALL"),
            org.mockito.kotlin.eq(DailyMarketDataBatchTriggerType.MANUAL),
            org.mockito.kotlin.eq(manualRequest),
            org.mockito.kotlin.eq(now)
        )

        Assertions.assertThatThrownBy(ThrowingCallable { listener.beforeJob(execution) }).isSameAs(startFailure)
        Mockito.verify<ManualBatchRequestService>(requestService, Mockito.never()).markRunning(requestId)

        org.mockito.kotlin.whenever(execution.getStatus()).thenReturn(BatchStatus.FAILED)
        org.mockito.kotlin.whenever(execution.getFailureExceptions())
            .thenReturn(java.util.List.of<Throwable>(startFailure))
        Mockito.doThrow(completionFailure).`when`<DailyBatchExecutionAuditService?>(auditService).complete(
            executionId,
            DailyMarketDataBatchExecutionStatus.FAILED,
            now
        )

        Assertions.assertThatThrownBy(ThrowingCallable { listener.afterJob(execution) }).isSameAs(completionFailure)
        Mockito.verify<ManualBatchRequestService>(requestService)
            .complete(requestId, BatchStatus.FAILED, false, startFailure.message)
    }

    @Test
    fun completedExecutionWithPendingSymbolsCompletesRequestWithWarnings() {
        val requestId = 2L
        val executionId = 20L
        val execution = execution(requestId, executionId)
        val step: StepExecution = Mockito.mock<StepExecution>(StepExecution::class.java)
        val context = ExecutionContext()
        context.putInt(BinanceBatchObservationContract.PENDING_SYMBOL_COUNT, 17)
        org.mockito.kotlin.whenever(step.getExecutionContext()).thenReturn(context)
        org.mockito.kotlin.whenever(execution.getStepExecutions())
            .thenReturn(java.util.Set.of<StepExecution>(step))
        org.mockito.kotlin.whenever(execution.getStatus()).thenReturn(BatchStatus.COMPLETED)
        org.mockito.kotlin.whenever(execution.getFailureExceptions())
            .thenReturn(mutableListOf<Throwable>())

        listener.afterJob(execution)

        Mockito.verify<DailyBatchExecutionAuditService>(auditService).complete(
            executionId,
            DailyMarketDataBatchExecutionStatus.COMPLETED,
            now
        )
        Mockito.verify<ManualBatchRequestService>(requestService).complete(requestId, BatchStatus.COMPLETED, true, "")
    }

    private fun execution(requestId: Long, executionId: Long): JobExecution {
        val execution: JobExecution = Mockito.mock<JobExecution>(JobExecution::class.java)
        val parameters: JobParameters? = Mockito.mock<JobParameters>(JobParameters::class.java)
        val instance: JobInstance? = Mockito.mock<JobInstance>(JobInstance::class.java)
        org.mockito.kotlin.whenever(execution.getJobParameters()).thenReturn(parameters)
        org.mockito.kotlin.whenever(parameters!!.getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID))
            .thenReturn(requestId.toString())
        org.mockito.kotlin.whenever(execution.getJobInstance()).thenReturn(instance)
        org.mockito.kotlin.whenever(instance!!.getJobName())
            .thenReturn(BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB)
        org.mockito.kotlin.whenever(execution.getId()).thenReturn(executionId)
        return execution
    }
}
