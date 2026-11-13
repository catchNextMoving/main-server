package wcwdfu.weasel.search.service

import java.util.EnumSet

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import java.time.Instant
import java.util.*

class ChartSearchCancellationServiceTest {
    private val searchRequestRepository: ChartSearchRequestRepository = Mockito.mock<ChartSearchRequestRepository>(
        ChartSearchRequestRepository::class.java
    )
    private val jobService: ChartSearchJobService? =
        Mockito.mock<ChartSearchJobService>(ChartSearchJobService::class.java)
    private val service = ChartSearchCancellationService(
        searchRequestRepository,
        jobService!!
    )

    @AfterEach
    fun clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization()
        }
    }

    @Test
    fun cancelsPendingAndRunningSearchesAndCleansPendingAnalysisImageAfterCommit() {
        val pending = request(100L, ChartSearchRequestStatus.PENDING)
        val running = request(101L, ChartSearchRequestStatus.RUNNING)
        org.mockito.kotlin.whenever(
            searchRequestRepository.findByThreadIdAndStatusInForUpdate(
                org.mockito.kotlin.eq(10L),
                org.mockito.kotlin.eq(
                    EnumSet.of<ChartSearchRequestStatus>(
                        ChartSearchRequestStatus.PENDING, ChartSearchRequestStatus.RUNNING
                    )
                )
            )
        ).thenReturn(java.util.List.of<ChartSearchRequest>(pending, running))
        TransactionSynchronizationManager.initSynchronization()

        service.cancelActiveForThread(10L)

        Mockito.verify<ChartSearchRequest>(pending).markCancelled(
            org.mockito.kotlin.eq("SEARCH_SESSION_DELETED"),
            org.mockito.kotlin.eq("Search cancelled because the search session was deleted."),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        Mockito.verify<ChartSearchRequest>(running).markCancelled(
            org.mockito.kotlin.eq("SEARCH_SESSION_DELETED"),
            org.mockito.kotlin.eq("Search cancelled because the search session was deleted."),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        Mockito.verify<ChartSearchJobService>(jobService, Mockito.never()).cleanupAnalysisImage(100L)
        TransactionSynchronizationManager.getSynchronizations()
            .forEach({ obj: TransactionSynchronization -> obj.afterCommit() })
        Mockito.verify<ChartSearchJobService>(jobService).cleanupAnalysisImage(100L)
        Mockito.verify<ChartSearchJobService>(jobService, Mockito.never()).cleanupAnalysisImage(101L)
    }

    private fun request(id: Long?, status: ChartSearchRequestStatus?): ChartSearchRequest {
        val request: ChartSearchRequest = Mockito.mock<ChartSearchRequest>(ChartSearchRequest::class.java)
        org.mockito.kotlin.whenever(request.id).thenReturn(id)
        org.mockito.kotlin.whenever(request.status).thenReturn(status)
        return request
    }
}
