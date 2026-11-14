package wcwdfu.weasel.search.service

import java.util.EnumSet

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.data.domain.PageRequest
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import java.time.Instant
import java.util.*

@Service
class ChartSearchRecoveryService(
    private val searchRequestRepository: ChartSearchRequestRepository,
    private val jobService: ChartSearchJobService,
    private val executionProperties: ChartSearchExecutionProperties
) {
    @Scheduled(fixedDelayString = "\${app.chart-search.recovery-interval-millis:60000}")
    @SchedulerLock(name = "weasel:api:chart-search-recovery", lockAtMostFor = "5m", lockAtLeastFor = "55s")
    fun recover() {
        val batch = PageRequest.of(0, executionProperties.recoveryBatchSize())
        val expiredIds = searchRequestRepository.findExpiredActiveIds(
            ACTIVE_STATUSES,
            Instant.now(),
            batch
        )
        for (searchRequestId in expiredIds) {
            try {
                jobService.failIfActive(
                    searchRequestId,
                    ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
                    "Search execution was interrupted or exceeded its allowed time."
                )
            } catch (exception: RuntimeException) {
                log.error("Failed to recover expired chart search. searchRequestId={}", searchRequestId, exception)
            }
        }

        val cleanupIds = searchRequestRepository.findTerminalIdsWithUndeletedAnalysisImages(batch)
        for (searchRequestId in cleanupIds) {
            try { jobService.cleanupAnalysisImage(searchRequestId) } catch (exception: RuntimeException) {
                log.warn(
                    "Failed to clean up chart search analysis image. searchRequestId={}",
                    searchRequestId,
                    exception
                )
            }
        }

        for (searchRequestId in searchRequestRepository.findTerminalIdsWithUndeletedRejectedImages(batch)) {
            jobService.cleanupRejectedImage(searchRequestId)
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ChartSearchRecoveryService::class.java)
        private val ACTIVE_STATUSES: EnumSet<ChartSearchRequestStatus> = EnumSet.of<ChartSearchRequestStatus>(
            ChartSearchRequestStatus.PENDING,
            ChartSearchRequestStatus.RUNNING
        )
    }
}
