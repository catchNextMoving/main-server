package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.admin.batch.api.request.AdminManualMonthlyRecoveryRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.user.account.domain.UserAccount;

class AdminManualMonthlyRecoveryServiceTest {

    private final DailyMarketDataManualRequestRepository repository = mock(DailyMarketDataManualRequestRepository.class);
    private final ManualBatchLauncher launcher = mock(ManualBatchLauncher.class);
    // September in Korea, still August in UTC.
    private final AdminManualDailyBatchService service = new AdminManualDailyBatchService(
        repository, launcher, Clock.fixed(Instant.parse("2026-08-31T16:00:00Z"), ZoneId.of("Asia/Seoul"))
    );
    private final UserAccount actor = mock(UserAccount.class);

    @BeforeEach
    void prepare() {
        when(actor.getId()).thenReturn(7L);
        when(actor.getEmail()).thenReturn("admin@example.com");
    }

    @Test
    void monthlyRequestUsesExistingLauncherAndRemainsQueryable() {
        stubPersistence();
        when(launcher.launch(21L)).thenReturn(new ManualBatchLauncher.LaunchResult(true, "SYSTEMD", "START_REQUESTED"));

        var response = service.createMonthly(input("2026-07", null, null, List.of(" btcusdt ", "BTCUSDT")), actor);

        assertThat(response.periodType()).isEqualTo("MONTHLY");
        assertThat(response.targetDay()).isNull();
        assertThat(response.targetMonth()).isEqualTo("2026-07");
        assertThat(response.marketTypes()).containsExactly("SPOT", "USD_M_FUTURES");
        assertThat(response.symbols()).containsExactly("BTCUSDT");
        assertThat(response.sourceIntervals()).containsExactly("5m", "1h", "1d");
        assertThat(response.quoteAssets()).containsExactly("USDT");
        assertThat(response.status()).isEqualTo("LAUNCH_REQUESTED");
        assertThat(response.requestedByEmail()).isEqualTo("admin@example.com");
        assertThat(response.reason()).isEqualTo("repair");
        assertThat(service.get(21L).targetMonth()).isEqualTo("2026-07");
        assertThat(service.list(1, 20).items()).hasSize(1);
        verify(launcher).launch(21L);
    }

    @Test
    void allSymbolsAndDisabledLauncherKeepAnExplicitQueuedRequest() {
        stubPersistence();
        when(launcher.launch(21L)).thenReturn(new ManualBatchLauncher.LaunchResult(false, "COMMAND_ONLY", "disabled"));

        var response = service.createMonthly(input("2026-07", List.of(MarketType.SPOT),
            DailyMarketDataManualSymbolSelectionMode.ALL, List.of()), actor);

        assertThat(response.symbolSelectionMode()).isEqualTo("ALL");
        assertThat(response.symbols()).isEmpty();
        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.launchRequestedAt()).isNull();
    }

    @Test
    void launcherFailureIsPersistedForPolling() {
        stubPersistence();
        when(launcher.launch(21L)).thenThrow(new IllegalStateException("host unavailable"));
        when(launcher.mode()).thenReturn("SYSTEMD_SOCKET");

        var response = service.createMonthly(input("2026-07", null, null, List.of("BTCUSDT")), actor);

        assertThat(response.status()).isEqualTo("LAUNCH_FAILED");
        assertThat(service.get(21L).errorMessage()).isEqualTo("host unavailable");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "2026-7", "2026-13", "0000-01", "2026-08", "2026-09", "2027-01", "2026-07-01"})
    void rejectsInvalidOrUnfinishedUtcMonthsBeforePersisting(String month) {
        assertThatThrownBy(() -> service.createMonthly(input(month, null, null, List.of("BTCUSDT")), actor))
            .isInstanceOf(AdminBatchApiException.class);
        verifyNoInteractions(repository, launcher);
    }

    @Test
    void rejectsInvalidScopeBeforePersisting() {
        for (var request : List.of(
            input("2026-07", List.of(MarketType.COIN_M_FUTURES), null, List.of("BTCUSDT")),
            input("2026-07", Arrays.asList((MarketType) null), null, List.of("BTCUSDT")),
            input("2026-07", null, null, List.of()),
            input("2026-07", null, DailyMarketDataManualSymbolSelectionMode.ALL, List.of("BTCUSDT")),
            input("2026-07", null, null, List.of("BTC;exit")),
            input("2026-07", null, null, List.of("ALL")),
            new AdminManualMonthlyRecoveryRequest("2026-07", null, null, List.of("BTCUSDT"), "x".repeat(501))
        )) {
            assertThatThrownBy(() -> service.createMonthly(request, actor)).isInstanceOf(AdminBatchApiException.class);
        }
        verifyNoInteractions(repository, launcher);
    }

    private AdminManualMonthlyRecoveryRequest input(
        String month, List<MarketType> markets, DailyMarketDataManualSymbolSelectionMode mode, List<String> symbols
    ) {
        return new AdminManualMonthlyRecoveryRequest(month, markets, mode, symbols, " repair ");
    }

    private void stubPersistence() {
        when(repository.saveAndFlush(any(DailyMarketDataManualRequest.class))).thenAnswer(invocation -> {
            DailyMarketDataManualRequest request = invocation.getArgument(0);
            ReflectionTestUtils.setField(request, "id", 21L);
            when(repository.findById(21L)).thenReturn(Optional.of(request));
            when(repository.findAllByOrderByCreatedAtDescIdDesc(any())).thenReturn(new PageImpl<>(List.of(request)));
            return request;
        });
    }
}
