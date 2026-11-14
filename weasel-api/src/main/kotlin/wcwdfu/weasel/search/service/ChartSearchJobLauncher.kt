package wcwdfu.weasel.search.service

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.stereotype.Service
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.infra.SearchEngineRequestException

@Service
class ChartSearchJobLauncher(
    @param:Qualifier("chartSearchTaskExecutor") private val taskExecutor: TaskExecutor,
    private val jobService: ChartSearchJobService
) {
    fun launch(searchRequestId: Long?) {
        try {
            taskExecutor.execute(Runnable {
                try {
                    if (!jobService.start(searchRequestId)) return@Runnable
                    jobService.completeWithSearchEngine(searchRequestId!!)
                } catch (exception: SearchEngineRequestException) {
                    failSafely(
                        searchRequestId,
                        exception.publicErrorCode(),
                        exception.message,
                        exception
                    )
                } catch (exception: Exception) {
                    failSafely(
                        searchRequestId,
                        ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
                        "Unexpected chart search failure.",
                        exception
                    )
                }
            })
        } catch (exception: TaskRejectedException) {
            failSafely(
                searchRequestId,
                ChartSearchErrorCode.SEARCH_CAPACITY_EXCEEDED,
                "Chart search executor capacity is temporarily full.",
                exception
            )
        }
    }

    private fun failSafely(
        searchRequestId: Long?,
        errorCode: ChartSearchErrorCode,
        errorMessage: String?,
        originalException: Exception?
    ) {
        log.error(
            "Chart search job failed. searchRequestId={}, errorCode={}",
            searchRequestId,
            errorCode.name,
            originalException
        )
        try { jobService.failIfActive(searchRequestId, errorCode, errorMessage) } catch (failureException: Exception) {
            log.error(
                "Failed to persist chart search failure. searchRequestId={}, errorCode={}",
                searchRequestId,
                errorCode.name,
                failureException
            )
        }
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(ChartSearchJobLauncher::class.java) }
}
