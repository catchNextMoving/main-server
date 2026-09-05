package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.admin.batch.api.request.AdminManualDailyBatchRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataManualRequestRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;

class AdminManualDailyBatchServiceTest {

    @Test
    void omittedMarketsAndIntervalsArePersistedAsExplicitAllSelections() {
        DailyMarketDataManualRequestRepository repository = mock(DailyMarketDataManualRequestRepository.class);
        ManualBatchLauncher launcher = mock(ManualBatchLauncher.class);
        Clock clock = Clock.fixed(Instant.parse("2026-08-19T00:00:00Z"), ZoneOffset.UTC);
        AdminManualDailyBatchService service = new AdminManualDailyBatchService(repository, launcher, clock);
        UserAccount actor = mock(UserAccount.class);
        when(actor.getId()).thenReturn(7L);
        when(actor.getEmail()).thenReturn("admin@example.com");
        when(repository.saveAndFlush(any(DailyMarketDataManualRequest.class))).thenAnswer(invocation -> {
            DailyMarketDataManualRequest request = invocation.getArgument(0);
            if (request.getId() == null) ReflectionTestUtils.setField(request, "id", 11L);
            return request;
        });
        when(launcher.launch(11L)).thenReturn(new ManualBatchLauncher.LaunchResult(
            true,
            "SYSTEMD",
            "START_REQUESTED"
        ));

        var response = service.create(
            new AdminManualDailyBatchRequest(
                LocalDate.parse("2026-08-18"),
                null,
                List.of(),
                null,
                List.of("btcusdt"),
                "repair"
            ),
            actor
        );

        ArgumentCaptor<DailyMarketDataManualRequest> captor =
            ArgumentCaptor.forClass(DailyMarketDataManualRequest.class);
        verify(repository, org.mockito.Mockito.times(2)).saveAndFlush(captor.capture());
        DailyMarketDataManualRequest stored = captor.getAllValues().getFirst();
        assertThat(stored.getMarketTypes()).containsExactly("SPOT", "USD_M_FUTURES");
        assertThat(stored.getSourceIntervals()).containsExactly("5m", "1h", "1d");
        assertThat(stored.getSymbols()).containsExactly("BTCUSDT");
        assertThat(response.generatedIntervals()).containsExactly(
            "5m", "15m", "30m", "1h", "2h", "4h", "6h", "8h", "12h", "1d", "3d", "1w"
        );
        assertThat(response.status()).isEqualTo("LAUNCH_REQUESTED");
        assertThat(response.periodType()).isEqualTo("DAILY");
        assertThat(response.targetDay()).isEqualTo(LocalDate.parse("2026-08-18"));
        assertThat(response.targetMonth()).isNull();
        assertThat(response.launchMode()).isEqualTo("SYSTEMD");
    }

    @Test
    void allSymbolSelectionPersistsAnUnambiguousAllScopeWithoutExplicitSymbols() {
        DailyMarketDataManualRequestRepository repository = mock(DailyMarketDataManualRequestRepository.class);
        ManualBatchLauncher launcher = mock(ManualBatchLauncher.class);
        AdminManualDailyBatchService service = new AdminManualDailyBatchService(
            repository,
            launcher,
            Clock.fixed(Instant.parse("2026-08-19T00:00:00Z"), ZoneOffset.UTC)
        );
        UserAccount actor = mock(UserAccount.class);
        when(actor.getId()).thenReturn(7L);
        when(actor.getEmail()).thenReturn("admin@example.com");
        when(repository.saveAndFlush(any(DailyMarketDataManualRequest.class))).thenAnswer(invocation -> {
            DailyMarketDataManualRequest request = invocation.getArgument(0);
            if (request.getId() == null) ReflectionTestUtils.setField(request, "id", 12L);
            return request;
        });
        when(launcher.launch(12L)).thenReturn(new ManualBatchLauncher.LaunchResult(
            true,
            "SYSTEMD",
            "START_REQUESTED"
        ));

        var response = service.create(
            new AdminManualDailyBatchRequest(
                LocalDate.parse("2026-08-18"),
                null,
                null,
                DailyMarketDataManualSymbolSelectionMode.ALL,
                List.of(),
                null
            ),
            actor
        );

        assertThat(response.symbolSelectionMode()).isEqualTo("ALL");
        assertThat(response.symbols()).isEmpty();
        assertThat(response.marketTypes()).containsExactly("SPOT", "USD_M_FUTURES");
        assertThat(response.sourceIntervals()).containsExactly("5m", "1h", "1d");
    }
}
