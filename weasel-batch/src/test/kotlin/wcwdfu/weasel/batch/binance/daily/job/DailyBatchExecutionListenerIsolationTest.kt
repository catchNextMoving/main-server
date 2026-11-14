package wcwdfu.weasel.batch.binance.daily.job

import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.batch.core.job.JobExecution
import org.springframework.batch.core.job.parameters.JobParameters
import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import java.time.Clock

class DailyBatchExecutionListenerIsolationTest {
    @Test
    fun automaticListenerIgnoresManualExecutionsEvenWhenRegisteredGlobally() {
        val auditService: DailyBatchExecutionAuditService? =
            Mockito.mock<DailyBatchExecutionAuditService>(DailyBatchExecutionAuditService::class.java)
        val listener = DailyBatchExecutionListener(
            auditService!!,
            Mockito.mock<Environment>(Environment::class.java),
            Clock.systemUTC()
        )
        val execution: JobExecution = Mockito.mock<JobExecution>(JobExecution::class.java)
        val parameters: JobParameters? = Mockito.mock<JobParameters>(JobParameters::class.java)
        org.mockito.kotlin.whenever(execution.getJobParameters()).thenReturn(parameters)
        org.mockito.kotlin.whenever(parameters!!.getString("manualRequestId")).thenReturn("10")

        listener.beforeJob(execution)
        listener.afterJob(execution)

        Mockito.verifyNoInteractions(auditService)
    }

    @Test
    fun manualListenerIgnoresAutomaticExecutionsEvenWhenRegisteredGlobally() {
        val auditService: DailyBatchExecutionAuditService? =
            Mockito.mock<DailyBatchExecutionAuditService>(DailyBatchExecutionAuditService::class.java)
        val requestService: ManualBatchRequestService? =
            Mockito.mock<ManualBatchRequestService>(ManualBatchRequestService::class.java)
        val listener = ManualDailyBatchExecutionListener(
            auditService!!,
            requestService!!,
            Mockito.mock<ManualDailyBatchRequestFactory>(ManualDailyBatchRequestFactory::class.java),
            Clock.systemUTC()
        )
        val execution: JobExecution = Mockito.mock<JobExecution>(JobExecution::class.java)
        val parameters: JobParameters? = Mockito.mock<JobParameters>(JobParameters::class.java)
        org.mockito.kotlin.whenever(execution.getJobParameters()).thenReturn(parameters)
        org.mockito.kotlin.whenever(parameters!!.getString("manualRequestId")).thenReturn(null)

        listener.beforeJob(execution)
        listener.afterJob(execution)

        Mockito.verifyNoInteractions(auditService, requestService)
    }
}
