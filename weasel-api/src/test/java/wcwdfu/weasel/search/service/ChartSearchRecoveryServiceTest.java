package wcwdfu.weasel.search.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;

class ChartSearchRecoveryServiceTest {

    private final ChartSearchRequestRepository searchRequestRepository =
        org.mockito.Mockito.mock(ChartSearchRequestRepository.class);
    private final ChartSearchJobService jobService = org.mockito.Mockito.mock(ChartSearchJobService.class);
    private final ChartSearchRecoveryService service = new ChartSearchRecoveryService(
        searchRequestRepository,
        jobService,
        new ChartSearchExecutionProperties(120, 100)
    );

    @Test
    void failsExpiredExecutionsAndCleansTerminalAnalysisImages() {
        when(searchRequestRepository.findExpiredActiveIds(anyCollection(), any(), any(Pageable.class)))
            .thenReturn(List.of(100L));
        when(searchRequestRepository.findTerminalIdsWithUndeletedAnalysisImages(any(Pageable.class)))
            .thenReturn(List.of(200L));
        when(searchRequestRepository.findTerminalIdsWithUndeletedRejectedImages(any(Pageable.class)))
            .thenReturn(List.of(300L));

        service.recover();

        verify(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
            "Search execution was interrupted or exceeded its allowed time."
        );
        verify(jobService).cleanupAnalysisImage(200L);
        verify(jobService).cleanupRejectedImage(300L);
    }
}
