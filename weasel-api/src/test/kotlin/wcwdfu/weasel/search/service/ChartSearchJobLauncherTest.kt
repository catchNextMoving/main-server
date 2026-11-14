package wcwdfu.weasel.search.service

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mockito
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.web.client.ResourceAccessException
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.infra.SearchEngineRequestException
import java.net.ConnectException

@ExtendWith(OutputCaptureExtension::class)
class ChartSearchJobLauncherTest {
    private val jobService: ChartSearchJobService =
        Mockito.mock<ChartSearchJobService>(ChartSearchJobService::class.java)

    @Test
    fun startsAndRunsAnAcceptedJob() {
        val directExecutor = TaskExecutor { obj: Runnable -> obj.run() }
        val launcher = ChartSearchJobLauncher(directExecutor, jobService)
        org.mockito.kotlin.whenever(jobService.start(100L)).thenReturn(true)

        launcher.launch(100L)

        Mockito.verify<ChartSearchJobService>(jobService).start(100L)
        Mockito.verify<ChartSearchJobService>(jobService).completeWithSearchEngine(100L)
    }

    @Test
    fun doesNotRunAJobThatCouldNotTransitionToRunning() {
        val directExecutor = TaskExecutor { obj: Runnable -> obj.run() }
        val launcher = ChartSearchJobLauncher(directExecutor, jobService)
        org.mockito.kotlin.whenever(jobService.start(100L)).thenReturn(false)

        launcher.launch(100L)

        Mockito.verify<ChartSearchJobService>(jobService, Mockito.never()).completeWithSearchEngine(100L)
    }

    @Test
    fun marksARejectedJobAsCapacityFailure() {
        val rejectingExecutor = TaskExecutor { task: Runnable ->
            throw TaskRejectedException("queue full")
        }
        val launcher = ChartSearchJobLauncher(rejectingExecutor, jobService)

        launcher.launch(100L)

        Mockito.verify<ChartSearchJobService>(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_CAPACITY_EXCEEDED,
            "Chart search executor capacity is temporarily full."
        )
    }

    @Test
    fun immediatelyFailsAndLogsAStartedJobWhenSearchEngineIsUnavailable(output: CapturedOutput?) {
        val directExecutor = TaskExecutor { obj: Runnable -> obj.run() }
        val launcher = ChartSearchJobLauncher(directExecutor, jobService)
        val exception = SearchEngineRequestException.unavailable(
            ResourceAccessException("I/O error", ConnectException("Connection refused"))
        )
        org.mockito.kotlin.whenever(jobService.start(100L)).thenReturn(true)
        Mockito.doThrow(exception).`when`<ChartSearchJobService?>(jobService).completeWithSearchEngine(100L)

        launcher.launch(100L)

        Mockito.verify<ChartSearchJobService>(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE,
            "Search engine is unavailable."
        )
        Assertions.assertThat(output).contains(
            "Chart search job failed. searchRequestId=100, errorCode=SEARCH_ENGINE_UNAVAILABLE",
            "SearchEngineRequestException"
        )
    }

    @Test
    fun doesNotPersistRawUnexpectedExceptionMessages() {
        val directExecutor = TaskExecutor { obj: Runnable -> obj.run() }
        val launcher = ChartSearchJobLauncher(directExecutor, jobService)
        org.mockito.kotlin.whenever(jobService.start(100L)).thenReturn(true)
        Mockito.doThrow(IllegalStateException("http://internal-host.example:8000 raw failure detail"))
            .`when`<ChartSearchJobService?>(jobService).completeWithSearchEngine(100L)

        launcher.launch(100L)

        Mockito.verify<ChartSearchJobService>(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
            "Unexpected chart search failure."
        )
    }
}
