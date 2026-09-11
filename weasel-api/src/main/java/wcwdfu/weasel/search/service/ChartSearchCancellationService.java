package wcwdfu.weasel.search.service;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;

@Service
public class ChartSearchCancellationService {

    private static final Logger log = LoggerFactory.getLogger(ChartSearchCancellationService.class);
    private static final EnumSet<ChartSearchRequestStatus> ACTIVE_STATUSES = EnumSet.of(
        ChartSearchRequestStatus.PENDING,
        ChartSearchRequestStatus.RUNNING
    );
    private static final String THREAD_DELETED_ERROR_CODE = "SEARCH_SESSION_DELETED";
    private static final String THREAD_DELETED_ERROR_MESSAGE = "Search cancelled because the search session was deleted.";

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChartSearchJobService jobService;

    public ChartSearchCancellationService(
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchJobService jobService
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.jobService = jobService;
    }

    @Transactional
    public void cancelActiveForThread(Long threadId) {
        List<ChartSearchRequest> activeRequests = searchRequestRepository.findByThreadIdAndStatusInForUpdate(
            threadId,
            ACTIVE_STATUSES
        );
        if (activeRequests.isEmpty()) return;

        Instant cancelledAt = Instant.now();
        List<Long> pendingRequestIds = activeRequests.stream()
            .filter(request -> request.getStatus() == ChartSearchRequestStatus.PENDING)
            .map(ChartSearchRequest::getId)
            .toList();
        activeRequests.forEach(request -> request.markCancelled(
            THREAD_DELETED_ERROR_CODE,
            THREAD_DELETED_ERROR_MESSAGE,
            cancelledAt
        ));
        cleanupPendingAnalysisImagesAfterCommit(pendingRequestIds);
    }

    private void cleanupPendingAnalysisImagesAfterCommit(List<Long> searchRequestIds) {
        if (searchRequestIds.isEmpty()) return;

        Runnable cleanup = () -> searchRequestIds.forEach(this::cleanupAnalysisImageSafely);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cleanup.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cleanup.run();
            }
        });
    }

    private void cleanupAnalysisImageSafely(Long searchRequestId) {
        try {
            jobService.cleanupAnalysisImage(searchRequestId);
        } catch (RuntimeException exception) {
            log.warn(
                "Failed to clean up a cancelled pending search analysis image. searchRequestId={}",
                searchRequestId,
                exception
            );
        }
    }
}
