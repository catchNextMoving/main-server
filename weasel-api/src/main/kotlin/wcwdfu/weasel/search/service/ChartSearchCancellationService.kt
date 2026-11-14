package wcwdfu.weasel.search.service

import java.util.EnumSet

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import java.time.Instant
import java.util.*

@Service
class ChartSearchCancellationService(
    private val searchRequestRepository: ChartSearchRequestRepository,
    private val jobService: ChartSearchJobService
) {
    @Transactional
    fun cancelActiveForThread(threadId: Long?) {
        val activeRequests = searchRequestRepository.findByThreadIdAndStatusInForUpdate(
            threadId,
            ACTIVE_STATUSES
        )
        if (activeRequests.isEmpty()) return

        val cancelledAt = Instant.now()
        val pendingRequestIds = activeRequests.stream()
            .filter { request: ChartSearchRequest -> request.status == ChartSearchRequestStatus.PENDING }
            .map<Long> { obj: ChartSearchRequest -> obj.id }
            .toList()
        activeRequests.forEach({ request: ChartSearchRequest ->
            request.markCancelled(
                THREAD_DELETED_ERROR_CODE,
                THREAD_DELETED_ERROR_MESSAGE,
                cancelledAt
            )
        })
        cleanupPendingAnalysisImagesAfterCommit(pendingRequestIds)
    }

    private fun cleanupPendingAnalysisImagesAfterCommit(searchRequestIds: MutableList<Long>) {
        if (searchRequestIds.isEmpty()) return

        val cleanup = Runnable {
            searchRequestIds.forEach({ searchRequestId: Long ->
                this.cleanupAnalysisImageSafely(searchRequestId)
            })
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cleanup.run()
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() { cleanup.run() }
        })
    }

    private fun cleanupAnalysisImageSafely(searchRequestId: Long?) {
        try { jobService.cleanupAnalysisImage(searchRequestId!!) } catch (exception: RuntimeException) {
            log.warn(
                "Failed to clean up a cancelled pending search analysis image. searchRequestId={}",
                searchRequestId,
                exception
            )
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ChartSearchCancellationService::class.java)
        private val ACTIVE_STATUSES: EnumSet<ChartSearchRequestStatus> = EnumSet.of<ChartSearchRequestStatus>(
            ChartSearchRequestStatus.PENDING,
            ChartSearchRequestStatus.RUNNING
        )
        private const val THREAD_DELETED_ERROR_CODE = "SEARCH_SESSION_DELETED"
        private const val THREAD_DELETED_ERROR_MESSAGE = "Search cancelled because the search session was deleted."
    }
}
