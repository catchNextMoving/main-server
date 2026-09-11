package wcwdfu.weasel.search.service;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;

class ChartSearchCancellationServiceTest {

    private final ChartSearchRequestRepository searchRequestRepository = mock(ChartSearchRequestRepository.class);
    private final ChartSearchJobService jobService = mock(ChartSearchJobService.class);
    private final ChartSearchCancellationService service = new ChartSearchCancellationService(
        searchRequestRepository,
        jobService
    );

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void cancelsPendingAndRunningSearchesAndCleansPendingAnalysisImageAfterCommit() {
        ChartSearchRequest pending = request(100L, ChartSearchRequestStatus.PENDING);
        ChartSearchRequest running = request(101L, ChartSearchRequestStatus.RUNNING);
        when(searchRequestRepository.findByThreadIdAndStatusInForUpdate(
            eq(10L),
            eq(EnumSet.of(ChartSearchRequestStatus.PENDING, ChartSearchRequestStatus.RUNNING))
        )).thenReturn(List.of(pending, running));
        TransactionSynchronizationManager.initSynchronization();

        service.cancelActiveForThread(10L);

        verify(pending).markCancelled(
            eq("SEARCH_SESSION_DELETED"),
            eq("Search cancelled because the search session was deleted."),
            org.mockito.ArgumentMatchers.any()
        );
        verify(running).markCancelled(
            eq("SEARCH_SESSION_DELETED"),
            eq("Search cancelled because the search session was deleted."),
            org.mockito.ArgumentMatchers.any()
        );
        verify(jobService, never()).cleanupAnalysisImage(100L);
        TransactionSynchronizationManager.getSynchronizations()
            .forEach(TransactionSynchronization::afterCommit);
        verify(jobService).cleanupAnalysisImage(100L);
        verify(jobService, never()).cleanupAnalysisImage(101L);
    }

    private ChartSearchRequest request(Long id, ChartSearchRequestStatus status) {
        ChartSearchRequest request = mock(ChartSearchRequest.class);
        when(request.getId()).thenReturn(id);
        when(request.getStatus()).thenReturn(status);
        return request;
    }
}
