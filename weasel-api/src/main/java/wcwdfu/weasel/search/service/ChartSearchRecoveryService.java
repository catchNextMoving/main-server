package wcwdfu.weasel.search.service;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository;

@Service
public class ChartSearchRecoveryService {

    private static final Logger log = LoggerFactory.getLogger(ChartSearchRecoveryService.class);
    private static final EnumSet<ChartSearchRequestStatus> ACTIVE_STATUSES = EnumSet.of(
        ChartSearchRequestStatus.PENDING,
        ChartSearchRequestStatus.RUNNING
    );

    private final ChartSearchRequestRepository searchRequestRepository;
    private final ChartSearchJobService jobService;
    private final ChartSearchExecutionProperties executionProperties;

    public ChartSearchRecoveryService(
        ChartSearchRequestRepository searchRequestRepository,
        ChartSearchJobService jobService,
        ChartSearchExecutionProperties executionProperties
    ) {
        this.searchRequestRepository = searchRequestRepository;
        this.jobService = jobService;
        this.executionProperties = executionProperties;
    }

    @Scheduled(fixedDelayString = "${app.chart-search.recovery-interval-millis:60000}")
    @SchedulerLock(
        name = "weasel:api:chart-search-recovery",
        lockAtMostFor = "5m",
        lockAtLeastFor = "55s"
    )
    public void recover() {
        PageRequest batch = PageRequest.of(0, executionProperties.recoveryBatchSize());
        List<Long> expiredIds = searchRequestRepository.findExpiredActiveIds(
            ACTIVE_STATUSES,
            Instant.now(),
            batch
        );
        for (Long searchRequestId : expiredIds) {
            try {
                jobService.failIfActive(
                    searchRequestId,
                    ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
                    "Search execution was interrupted or exceeded its allowed time."
                );
            } catch (RuntimeException exception) {
                log.error("Failed to recover expired chart search. searchRequestId={}", searchRequestId, exception);
            }
        }

        List<Long> cleanupIds = searchRequestRepository.findTerminalIdsWithUndeletedAnalysisImages(batch);
        for (Long searchRequestId : cleanupIds) {
            try {
                jobService.cleanupAnalysisImage(searchRequestId);
            } catch (RuntimeException exception) {
                log.warn("Failed to clean up chart search analysis image. searchRequestId={}", searchRequestId, exception);
            }
        }

        for (Long searchRequestId : searchRequestRepository.findTerminalIdsWithUndeletedRejectedImages(batch)) {
            jobService.cleanupRejectedImage(searchRequestId);
        }
    }
}
