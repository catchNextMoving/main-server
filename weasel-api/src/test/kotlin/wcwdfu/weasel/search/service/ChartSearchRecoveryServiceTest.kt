package wcwdfu.weasel.search.service

import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.data.domain.Pageable
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import java.time.Instant

class ChartSearchRecoveryServiceTest {
    private val searchRequestRepository: ChartSearchRequestRepository = Mockito.mock<ChartSearchRequestRepository>(
        ChartSearchRequestRepository::class.java
    )
    private val jobService: ChartSearchJobService? =
        Mockito.mock<ChartSearchJobService>(ChartSearchJobService::class.java)
    private val service = ChartSearchRecoveryService(
        searchRequestRepository,
        jobService!!,
        ChartSearchExecutionProperties(120, 100)
    )

    @Test
    fun failsExpiredExecutionsAndCleansTerminalAnalysisImages() {
        org.mockito.kotlin.whenever(
            searchRequestRepository.findExpiredActiveIds(
                ArgumentMatchers.anyCollection<ChartSearchRequestStatus?>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.any<Pageable>()
            )
        )
            .thenReturn(mutableListOf<Long>(100L))
        org.mockito.kotlin.whenever(
            searchRequestRepository.findTerminalIdsWithUndeletedAnalysisImages(
                org.mockito.kotlin.any<Pageable>()
            )
        )
            .thenReturn(mutableListOf<Long>(200L))
        org.mockito.kotlin.whenever(
            searchRequestRepository.findTerminalIdsWithUndeletedRejectedImages(
                org.mockito.kotlin.any<Pageable>()
            )
        )
            .thenReturn(mutableListOf<Long>(300L))

        service.recover()

        Mockito.verify<ChartSearchJobService>(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
            "Search execution was interrupted or exceeded its allowed time."
        )
        Mockito.verify<ChartSearchJobService>(jobService).cleanupAnalysisImage(200L)
        Mockito.verify<ChartSearchJobService>(jobService).cleanupRejectedImage(300L)
    }
}
