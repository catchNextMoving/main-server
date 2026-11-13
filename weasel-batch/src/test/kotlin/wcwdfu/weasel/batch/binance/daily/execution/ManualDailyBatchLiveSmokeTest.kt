package wcwdfu.weasel.batch.binance.daily.execution

import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.batch.core.BatchStatus
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.PageRequest
import wcwdfu.weasel.batch.binance.daily.job.ManualDailyBatchRequestFactory
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequestStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.function.Supplier

@Tag("large")
@SpringBootTest(properties = ["binance.ingestion.enabled=false"])
@EnabledIfEnvironmentVariable(named = "WEASEL_LIVE_SMOKE", matches = "true")
class ManualDailyBatchLiveSmokeTest @Autowired constructor(
    private val userRepository: UserAccountRepository,
    private val requestRepository: DailyMarketDataManualRequestRepository,
    private val requestService: ManualBatchRequestService,
    private val pipelineService: DailyMarketDataPipelineService,
    private val requestFactory: ManualDailyBatchRequestFactory
) {
    @Test
    @kotlin.Throws(Exception::class)
    fun explicitBitcoinSpotRequestRunsTheRealDailyPipelineEndToEnd() {
        val actor = userRepository.findAll(PageRequest.of(0, 1)).stream().findFirst()
            .orElseThrow<IllegalStateException>(Supplier { IllegalStateException("A local user account is required for the live smoke test.") })
        val configuredTargetDay = System.getenv("WEASEL_LIVE_SMOKE_TARGET_DAY")
        val targetDay = if (configuredTargetDay == null || configuredTargetDay.isBlank())
            LocalDate.now(ZoneOffset.UTC).minusDays(2)
        else
            LocalDate.parse(configuredTargetDay)
        val request: DailyMarketDataManualRequest = requestRepository.saveAndFlush<DailyMarketDataManualRequest>(
            wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest(
                targetDay,
                mutableListOf<kotlin.String>("SPOT"),
                wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode.EXPLICIT,
                mutableListOf<kotlin.String>("BTCUSDT"),
                mutableListOf<kotlin.String>("5m", "1h", "1d"),
                mutableListOf<kotlin.String>("USDT"),
                actor.id,
                actor.email,
                "live smoke test",
                Instant.now()
            )
        )
        val pipelineRequest = requestFactory.coordinatorRequest(request.id).pipelineRequest

        requestService.markRunning(request.id!!)
        val result = pipelineService.run(pipelineRequest!!)
        requestService.complete(
            request.id!!,
            if (result!!.status == DailyMarketDataRunStatus.COMPLETED) BatchStatus.COMPLETED else BatchStatus.FAILED,
            false,
            result.status!!.name
        )

        Assertions.assertThat<DailyMarketDataRunStatus?>(result.status).isEqualTo(DailyMarketDataRunStatus.COMPLETED)
        Assertions.assertThat(result.expectedFileCount).isEqualTo(3)
        Assertions.assertThat(result.importedFileCount).isEqualTo(3)
        Assertions.assertThat(result.aggregatedRowCount).isGreaterThan(0)
        Assertions.assertThat(result.completedSymbolCount).isEqualTo(1)
        Assertions.assertThat<DailyMarketDataManualRequestStatus?>(
            requestRepository.findById(request.id!!).orElseThrow().status
        )
            .isEqualTo(DailyMarketDataManualRequestStatus.COMPLETED)
    }
}
