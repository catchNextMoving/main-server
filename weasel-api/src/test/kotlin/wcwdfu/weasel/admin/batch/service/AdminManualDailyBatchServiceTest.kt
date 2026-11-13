package wcwdfu.weasel.admin.batch.service

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.admin.batch.api.request.AdminManualDailyBatchRequest
import wcwdfu.weasel.admin.batch.service.ManualBatchLauncher.LaunchResult
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class AdminManualDailyBatchServiceTest {
    @Test
    fun omittedMarketsAndIntervalsArePersistedAsExplicitAllSelections() {
        val repository: DailyMarketDataManualRequestRepository = Mockito.mock<DailyMarketDataManualRequestRepository>(
            DailyMarketDataManualRequestRepository::class.java
        )
        val launcher: ManualBatchLauncher = Mockito.mock<ManualBatchLauncher>(ManualBatchLauncher::class.java)
        val clock = Clock.fixed(Instant.parse("2026-08-19T00:00:00Z"), ZoneOffset.UTC)
        val service = AdminManualDailyBatchService(repository, launcher, clock)
        val actor: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(actor.id).thenReturn(7L)
        org.mockito.kotlin.whenever(actor.email).thenReturn("admin@example.com")
        org.mockito.kotlin.whenever(
            repository.saveAndFlush<DailyMarketDataManualRequest>(
                org.mockito.kotlin.any<DailyMarketDataManualRequest>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val request = invocation.getArgument<DailyMarketDataManualRequest?>(0)
            if (request.id == null) ReflectionTestUtils.setField(request, "id", 11L)
            request
        })
        org.mockito.kotlin.whenever(launcher.launch(11L)).thenReturn(
            LaunchResult(
                true,
                "SYSTEMD",
                "START_REQUESTED"
            )
        )

        val response = service.create(
            AdminManualDailyBatchRequest(
                LocalDate.parse("2026-08-18"),
                null,
                mutableListOf<String>(),
                null,
                mutableListOf<String>("btcusdt"),
                "repair"
            ),
            actor
        )

        val captor =
            org.mockito.kotlin.argumentCaptor<DailyMarketDataManualRequest>()
        Mockito.verify<DailyMarketDataManualRequestRepository>(repository, Mockito.times(2))
            .saveAndFlush<DailyMarketDataManualRequest>(captor.capture())
        val stored: DailyMarketDataManualRequest = captor.allValues.first()
        Assertions.assertThat<String?>(stored.getMarketTypes()).containsExactly("SPOT", "USD_M_FUTURES")
        Assertions.assertThat<String?>(stored.getSourceIntervals()).containsExactly("5m", "1h", "1d")
        Assertions.assertThat<String?>(stored.getSymbols()).containsExactly("BTCUSDT")
        Assertions.assertThat<String?>(response.generatedIntervals).containsExactly(
            "5m", "15m", "30m", "1h", "2h", "4h", "6h", "8h", "12h", "1d", "3d", "1w"
        )
        Assertions.assertThat(response.status).isEqualTo("LAUNCH_REQUESTED")
        Assertions.assertThat(response.periodType).isEqualTo("DAILY")
        Assertions.assertThat(response.targetDay).isEqualTo(LocalDate.parse("2026-08-18"))
        Assertions.assertThat(response.targetMonth).isNull()
        Assertions.assertThat(response.launchMode).isEqualTo("SYSTEMD")
    }

    @Test
    fun allSymbolSelectionPersistsAnUnambiguousAllScopeWithoutExplicitSymbols() {
        val repository: DailyMarketDataManualRequestRepository = Mockito.mock<DailyMarketDataManualRequestRepository>(
            DailyMarketDataManualRequestRepository::class.java
        )
        val launcher: ManualBatchLauncher = Mockito.mock<ManualBatchLauncher>(ManualBatchLauncher::class.java)
        val service = AdminManualDailyBatchService(
            repository,
            launcher,
            Clock.fixed(Instant.parse("2026-08-19T00:00:00Z"), ZoneOffset.UTC)
        )
        val actor: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(actor.id).thenReturn(7L)
        org.mockito.kotlin.whenever(actor.email).thenReturn("admin@example.com")
        org.mockito.kotlin.whenever(
            repository.saveAndFlush<DailyMarketDataManualRequest>(
                org.mockito.kotlin.any<DailyMarketDataManualRequest>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val request = invocation.getArgument<DailyMarketDataManualRequest?>(0)
            if (request.id == null) ReflectionTestUtils.setField(request, "id", 12L)
            request
        })
        org.mockito.kotlin.whenever(launcher.launch(12L)).thenReturn(
            LaunchResult(
                true,
                "SYSTEMD",
                "START_REQUESTED"
            )
        )

        val response = service.create(
            AdminManualDailyBatchRequest(
                LocalDate.parse("2026-08-18"),
                null,
                null,
                DailyMarketDataManualSymbolSelectionMode.ALL,
                mutableListOf<String>(),
                null
            ),
            actor
        )

        Assertions.assertThat(response.symbolSelectionMode).isEqualTo("ALL")
        Assertions.assertThat<String?>(response.symbols).isEmpty()
        Assertions.assertThat<String?>(response.marketTypes).containsExactly("SPOT", "USD_M_FUTURES")
        Assertions.assertThat<String?>(response.sourceIntervals).containsExactly("5m", "1h", "1d")
    }
}
