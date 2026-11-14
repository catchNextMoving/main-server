package wcwdfu.weasel.admin.batch.service

import java.util.Arrays
import java.util.Optional

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.admin.batch.api.request.AdminManualMonthlyRecoveryRequest
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestSummary
import wcwdfu.weasel.admin.batch.service.ManualBatchLauncher.LaunchResult
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.*

class AdminManualMonthlyRecoveryServiceTest {
    private val repository: DailyMarketDataManualRequestRepository =
        Mockito.mock<DailyMarketDataManualRequestRepository>(
            DailyMarketDataManualRequestRepository::class.java
        )
    private val launcher: ManualBatchLauncher = Mockito.mock<ManualBatchLauncher>(ManualBatchLauncher::class.java)

    // September in Korea, still August in UTC.
    private val service = AdminManualDailyBatchService(
        repository, launcher, Clock.fixed(Instant.parse("2026-08-31T16:00:00Z"), ZoneId.of("Asia/Seoul"))
    )
    private val actor: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)

    @BeforeEach
    fun prepare() {
        org.mockito.kotlin.whenever(actor.id).thenReturn(7L)
        org.mockito.kotlin.whenever(actor.email).thenReturn("admin@example.com")
    }

    @Test
    fun monthlyRequestUsesExistingLauncherAndRemainsQueryable() {
        stubPersistence()
        org.mockito.kotlin.whenever(launcher.launch(21L)).thenReturn(LaunchResult(true, "SYSTEMD", "START_REQUESTED"))

        val response =
            service.createMonthly(input("2026-07", null, null, mutableListOf<String>(" btcusdt ", "BTCUSDT")), actor)

        Assertions.assertThat(response.periodType).isEqualTo("MONTHLY")
        Assertions.assertThat(response.targetDay).isNull()
        Assertions.assertThat(response.targetMonth).isEqualTo("2026-07")
        Assertions.assertThat<String?>(response.marketTypes).containsExactly("SPOT", "USD_M_FUTURES")
        Assertions.assertThat<String?>(response.symbols).containsExactly("BTCUSDT")
        Assertions.assertThat<String?>(response.sourceIntervals).containsExactly("5m", "1h", "1d")
        Assertions.assertThat<String?>(response.quoteAssets).containsExactly("USDT")
        Assertions.assertThat(response.status).isEqualTo("LAUNCH_REQUESTED")
        Assertions.assertThat(response.requestedByEmail).isEqualTo("admin@example.com")
        Assertions.assertThat(response.reason).isEqualTo("repair")
        Assertions.assertThat(service.get(21L).targetMonth).isEqualTo("2026-07")
        Assertions.assertThat<ManualBatchRequestSummary?>(service.list(1, 20).items).hasSize(1)
        Mockito.verify<ManualBatchLauncher>(launcher).launch(21L)
    }

    @Test
    fun allSymbolsAndDisabledLauncherKeepAnExplicitQueuedRequest() {
        stubPersistence()
        org.mockito.kotlin.whenever(launcher.launch(21L)).thenReturn(LaunchResult(false, "COMMAND_ONLY", "disabled"))

        val response = service.createMonthly(
            input(
                "2026-07", java.util.List.of<MarketType>(MarketType.SPOT),
                DailyMarketDataManualSymbolSelectionMode.ALL, mutableListOf<String>()
            ), actor
        )

        Assertions.assertThat(response.symbolSelectionMode).isEqualTo("ALL")
        Assertions.assertThat<String?>(response.symbols).isEmpty()
        Assertions.assertThat(response.status).isEqualTo("QUEUED")
        Assertions.assertThat(response.launchRequestedAt).isNull()
    }

    @Test
    fun launcherFailureIsPersistedForPolling() {
        stubPersistence()
        org.mockito.kotlin.whenever(launcher.launch(21L)).thenThrow(IllegalStateException("host unavailable"))
        org.mockito.kotlin.whenever(launcher.mode()).thenReturn("SYSTEMD_SOCKET")

        val response = service.createMonthly(input("2026-07", null, null, mutableListOf<String>("BTCUSDT")), actor)

        Assertions.assertThat(response.status).isEqualTo("LAUNCH_FAILED")
        Assertions.assertThat(service.get(21L).errorMessage).isEqualTo("host unavailable")
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = [" ", "2026-7", "2026-13", "0000-01", "2026-08", "2026-09", "2027-01", "2026-07-01"])
    fun rejectsInvalidOrUnfinishedUtcMonthsBeforePersisting(month: String?) {
        Assertions.assertThatThrownBy(ThrowingCallable {
            service.createMonthly(
                input(
                    month,
                    null,
                    null,
                    mutableListOf<String>("BTCUSDT")
                ), actor
            )
        })
            .isInstanceOf(AdminBatchApiException::class.java)
        Mockito.verifyNoInteractions(repository, launcher)
    }

    @Test
    fun rejectsInvalidScopeBeforePersisting() {
        for (request in java.util.List.of<AdminManualMonthlyRecoveryRequest>(
            input("2026-07", java.util.List.of<MarketType>(MarketType.COIN_M_FUTURES), null, mutableListOf<String>("BTCUSDT")),
            input("2026-07", Arrays.asList<MarketType?>(null as MarketType?), null, mutableListOf<String>("BTCUSDT")),
            input("2026-07", null, null, mutableListOf<String>()),
            input("2026-07", null, DailyMarketDataManualSymbolSelectionMode.ALL, mutableListOf<String>("BTCUSDT")),
            input("2026-07", null, null, mutableListOf<String>("BTC;exit")),
            input("2026-07", null, null, mutableListOf<String>("ALL")),
            AdminManualMonthlyRecoveryRequest("2026-07", null, null, mutableListOf<String>("BTCUSDT"), "x".repeat(501))
        )) {
            Assertions.assertThatThrownBy(ThrowingCallable { service.createMonthly(request, actor) })
                .isInstanceOf(AdminBatchApiException::class.java)
        }
        Mockito.verifyNoInteractions(repository, launcher)
    }

    private fun input(
        month: String?,
        markets: MutableList<MarketType>?,
        mode: DailyMarketDataManualSymbolSelectionMode?,
        symbols: MutableList<String>?
    ): AdminManualMonthlyRecoveryRequest {
        return AdminManualMonthlyRecoveryRequest(month, markets, mode, symbols, " repair ")
    }

    private fun stubPersistence() {
        org.mockito.kotlin.whenever(
            repository.saveAndFlush<DailyMarketDataManualRequest>(
                org.mockito.kotlin.any<DailyMarketDataManualRequest>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val request = invocation.getArgument<DailyMarketDataManualRequest?>(0)
            ReflectionTestUtils.setField(request, "id", 21L)
            org.mockito.kotlin.whenever(repository.findById(21L))
                .thenReturn(Optional.of<DailyMarketDataManualRequest>(request))
            org.mockito.kotlin.whenever(
                repository.findAllByOrderByCreatedAtDescIdDesc(
                    org.mockito.kotlin.anyOrNull<Pageable>()
                )
            ).thenReturn(
                PageImpl<DailyMarketDataManualRequest>(
                    java.util.List.of<DailyMarketDataManualRequest>(request)
                )
            )
            request
        })
    }
}
