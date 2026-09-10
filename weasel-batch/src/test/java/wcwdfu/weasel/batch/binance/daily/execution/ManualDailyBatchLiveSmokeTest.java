package wcwdfu.weasel.batch.binance.daily.execution;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.batch.core.BatchStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import wcwdfu.weasel.batch.binance.daily.job.ManualDailyBatchRequestFactory;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

@Tag("large")
@SpringBootTest(properties = "binance.ingestion.enabled=false")
@EnabledIfEnvironmentVariable(named = "WEASEL_LIVE_SMOKE", matches = "true")
class ManualDailyBatchLiveSmokeTest {

    private final UserAccountRepository userRepository;
    private final DailyMarketDataManualRequestRepository requestRepository;
    private final ManualBatchRequestService requestService;
    private final DailyMarketDataPipelineService pipelineService;
    private final ManualDailyBatchRequestFactory requestFactory;

    @Autowired
    ManualDailyBatchLiveSmokeTest(
        UserAccountRepository userRepository,
        DailyMarketDataManualRequestRepository requestRepository,
        ManualBatchRequestService requestService,
        DailyMarketDataPipelineService pipelineService,
        ManualDailyBatchRequestFactory requestFactory
    ) {
        this.userRepository = userRepository;
        this.requestRepository = requestRepository;
        this.requestService = requestService;
        this.pipelineService = pipelineService;
        this.requestFactory = requestFactory;
    }

    @Test
    void explicitBitcoinSpotRequestRunsTheRealDailyPipelineEndToEnd() throws Exception {
        var actor = userRepository.findAll(PageRequest.of(0, 1)).stream().findFirst()
            .orElseThrow(() -> new IllegalStateException("A local user account is required for the live smoke test."));
        String configuredTargetDay = System.getenv("WEASEL_LIVE_SMOKE_TARGET_DAY");
        LocalDate targetDay = configuredTargetDay == null || configuredTargetDay.isBlank()
            ? LocalDate.now(java.time.ZoneOffset.UTC).minusDays(2)
            : LocalDate.parse(configuredTargetDay);
        DailyMarketDataManualRequest request = requestRepository.saveAndFlush(new DailyMarketDataManualRequest(
            targetDay,
            List.of("SPOT"),
            DailyMarketDataManualSymbolSelectionMode.EXPLICIT,
            List.of("BTCUSDT"),
            List.of("5m", "1h", "1d"),
            List.of("USDT"),
            actor.getId(),
            actor.getEmail(),
            "live smoke test",
            Instant.now()
        ));
        var pipelineRequest = requestFactory.coordinatorRequest(request.getId()).pipelineRequest();

        requestService.markRunning(request.getId());
        var result = pipelineService.run(pipelineRequest);
        requestService.complete(
            request.getId(),
            result.status() == DailyMarketDataRunStatus.COMPLETED ? BatchStatus.COMPLETED : BatchStatus.FAILED,
            false,
            result.status().name()
        );

        assertThat(result.status()).isEqualTo(DailyMarketDataRunStatus.COMPLETED);
        assertThat(result.expectedFileCount()).isEqualTo(3);
        assertThat(result.importedFileCount()).isEqualTo(3);
        assertThat(result.aggregatedRowCount()).isGreaterThan(0);
        assertThat(result.completedSymbolCount()).isEqualTo(1);
        assertThat(requestRepository.findById(request.getId()).orElseThrow().getStatus())
            .isEqualTo(DailyMarketDataManualRequestStatus.COMPLETED);
    }
}
