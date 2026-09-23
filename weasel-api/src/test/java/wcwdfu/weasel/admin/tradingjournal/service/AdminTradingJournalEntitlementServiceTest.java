package wcwdfu.weasel.admin.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.user.OAuth2User;
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController.UpdateEntitlementRequest;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountService;

class AdminTradingJournalEntitlementServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-21T00:00:00Z");
    private final UserAccountService userAccountService = mock(UserAccountService.class);
    private final TradingJournalRepository repository = mock(TradingJournalRepository.class);
    private final TradingJournalPolicyService policyService = mock(TradingJournalPolicyService.class);
    private final AdminTradingJournalEntitlementService service = new AdminTradingJournalEntitlementService(
        userAccountService, repository, policyService, Clock.fixed(NOW, ZoneOffset.UTC)
    );

    @Test
    void missingConfigurationIsReturnedAsNullableFieldsWithEffectiveFreePolicy() {
        OAuth2User principal = adminPrincipal();
        when(repository.findUserRole(7L)).thenReturn(Optional.of("USER"));
        when(repository.findJournalEntitlement(7L)).thenReturn(Optional.empty());
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000));

        var response = service.get(principal, 7L);

        assertThat(response.configuredTier()).isNull();
        assertThat(response.updatedByUserId()).isNull();
        assertThat(response.effectiveJournalTier()).isEqualTo("FREE");
    }

    @Test
    void settingFreeExplicitlyResetsTheIndependentJournalEntitlement() {
        OAuth2User principal = adminPrincipal();
        UserAccount actor = userAccountService.getByGoogleSubOrThrow("admin-sub");
        when(repository.findUserRole(7L)).thenReturn(Optional.of("USER"));
        JournalEntitlementRecord saved = new JournalEntitlementRecord(
            7L, "FREE", NOW, null, "MANUAL_ADMIN", 99L, NOW, NOW
        );
        when(repository.upsertJournalEntitlement(7L, "FREE", NOW, null, "MANUAL_ADMIN", 99L))
            .thenReturn(saved);
        when(policyService.resolve(7L)).thenReturn(new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000));

        var response = service.update(principal, 7L, new UpdateEntitlementRequest("free", null, null, null));

        assertThat(response.configuredTier()).isEqualTo("FREE");
        assertThat(response.effectiveJournalTier()).isEqualTo("FREE");
        verify(repository).upsertJournalEntitlement(7L, "FREE", NOW, null, "MANUAL_ADMIN", actor.getId());
    }

    private OAuth2User adminPrincipal() {
        OAuth2User principal = mock(OAuth2User.class);
        UserAccount actor = mock(UserAccount.class);
        when(principal.<String>getAttribute("sub")).thenReturn("admin-sub");
        when(userAccountService.getByGoogleSubOrThrow("admin-sub")).thenReturn(actor);
        when(actor.getRole()).thenReturn(UserRole.ADMIN);
        when(actor.getId()).thenReturn(99L);
        return principal;
    }
}
