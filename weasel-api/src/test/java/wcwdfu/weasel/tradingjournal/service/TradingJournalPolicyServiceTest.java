package wcwdfu.weasel.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.UserRole;

class TradingJournalPolicyServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-21T00:00:00Z");
    private final TradingJournalRepository repository = mock(TradingJournalRepository.class);
    private final TradingJournalPolicyService service = new TradingJournalPolicyService(
        repository, Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void ordinaryUserWithoutActivePaidEntitlementUsesFreePolicy() {
        when(repository.findUserRole(7L)).thenReturn(Optional.of("USER"));
        when(repository.findJournalEntitlement(7L)).thenReturn(Optional.empty());

        var policy = service.resolve(7L);

        assertThat(policy.tier()).isEqualTo(JournalTier.FREE);
        assertThat(policy.historyYears()).isEqualTo(3);
        assertThat(policy.maxFills()).isEqualTo(50_000);
        assertThat(policy.maxLedgerEvents()).isEqualTo(100_000);
        assertThat(service.cutoff(policy, NOW)).isEqualTo(Instant.parse("2023-09-21T00:00:00Z"));
    }

    @Test
    void administratorUsesPaidPolicyWithoutASeparateEntitlement() {
        when(repository.findUserRole(7L)).thenReturn(Optional.of("ADMIN"));
        when(repository.findJournalEntitlement(7L)).thenReturn(Optional.empty());

        var policy = service.resolve(7L);
        assertThat(policy.tier()).isEqualTo(JournalTier.PAID);
        assertThat(policy.historyYears()).isEqualTo(6);
        assertThat(policy.maxFills()).isEqualTo(150_000);
        assertThat(policy.maxLedgerEvents()).isEqualTo(300_000);
        assertThat(service.cutoff(policy, NOW)).isEqualTo(Instant.parse("2020-09-21T00:00:00Z"));
    }

    @Test
    void paidEntitlementIsActiveFromValidFromAndExpiresAtValidUntil() {
        when(repository.findUserRole(7L)).thenReturn(Optional.of("USER"));
        when(repository.findJournalEntitlement(7L)).thenReturn(Optional.of(entitlement(
            NOW.plusSeconds(1), NOW.plusSeconds(2)
        )));
        assertThat(service.resolve(7L).tier()).isEqualTo(JournalTier.FREE);

        when(repository.findJournalEntitlement(7L)).thenReturn(Optional.of(entitlement(
            NOW, NOW.plusSeconds(1)
        )));
        var paidPolicy = service.resolve(7L);
        assertThat(paidPolicy.tier()).isEqualTo(JournalTier.PAID);
        assertThat(paidPolicy.historyYears()).isEqualTo(6);
        assertThat(paidPolicy.maxFills()).isEqualTo(150_000);
        assertThat(paidPolicy.maxLedgerEvents()).isEqualTo(300_000);

        when(repository.findJournalEntitlement(7L)).thenReturn(Optional.of(entitlement(
            NOW.minusSeconds(1), NOW
        )));
        assertThat(service.resolve(7L).tier()).isEqualTo(JournalTier.FREE);
    }

    private JournalEntitlementRecord entitlement(Instant validFrom, Instant validUntil) {
        return new JournalEntitlementRecord(
            7L, "PAID", validFrom, validUntil, "TEST", 1L, NOW.minusSeconds(10), NOW.minusSeconds(10)
        );
    }

    @Test
    void batchKeepsAdministratorOverrideAndEntitlementBoundaries() {
        Map<Long, UserRole> roles = Map.of(7L, UserRole.USER, 8L, UserRole.USER, 9L, UserRole.ADMIN);
        when(repository.findJournalEntitlements(roles.keySet())).thenReturn(List.of(entitlement(NOW, NOW.plusSeconds(1))));
        var policies = service.resolveAll(roles, NOW);
        assertThat(policies.get(7L).tier()).isEqualTo(JournalTier.PAID);
        assertThat(policies.get(8L).tier()).isEqualTo(JournalTier.FREE);
        assertThat(policies.get(9L).tier()).isEqualTo(JournalTier.PAID);

        assertThat(service.resolveAll(roles, NOW.plusSeconds(1)).get(7L).tier()).isEqualTo(JournalTier.FREE);
        assertThat(service.resolveAll(roles, NOW.minusSeconds(1)).get(7L).tier()).isEqualTo(JournalTier.FREE);
    }

    @Test
    void emptyBatchDoesNotQueryEntitlements() {
        assertThat(service.resolveAll(Map.of(), NOW)).isEmpty();
        verifyNoInteractions(repository);
    }
}
