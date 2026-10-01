package wcwdfu.weasel.tradingjournal.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord;
import wcwdfu.weasel.user.account.domain.UserRole;

@Service
public class TradingJournalPolicyService {

    private final TradingJournalRepository repository;
    private final Clock clock;

    public TradingJournalPolicyService(TradingJournalRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public JournalPolicy resolve(long userAccountId) {
        return resolve(userAccountId, clock.instant());
    }

    JournalPolicy resolve(long userAccountId, Instant now) {
        String role = repository.findUserRole(userAccountId).orElseThrow(() ->
            new TradingJournalApiException(
                org.springframework.http.HttpStatus.NOT_FOUND,
                "TRADING_JOURNAL_USER_NOT_FOUND",
                "User account was not found."
            ));
        JournalEntitlementRecord entitlement = repository.findJournalEntitlement(userAccountId).orElse(null);
        return policy(role, entitlement, now);
    }

    @Transactional(readOnly = true)
    public Map<Long, JournalPolicy> resolveAll(Map<Long, UserRole> roles, Instant asOf) {
        if (roles.isEmpty()) return Map.of();
        Map<Long, JournalEntitlementRecord> entitlements = new HashMap<>();
        repository.findJournalEntitlements(roles.keySet()).forEach(entitlement ->
            entitlements.put(entitlement.userAccountId(), entitlement)
        );
        Map<Long, JournalPolicy> policies = new HashMap<>();
        roles.forEach((userId, role) ->
            policies.put(userId, policy(role.name(), entitlements.get(userId), asOf))
        );
        return policies;
    }

    private JournalPolicy policy(String role, JournalEntitlementRecord entitlement, Instant now) {
        boolean activePaidEntitlement = entitlement != null
            && "PAID".equals(entitlement.tier())
            && !now.isBefore(entitlement.validFrom())
            && (entitlement.validUntil() == null || now.isBefore(entitlement.validUntil()));
        boolean paid = "ADMIN".equals(role) || activePaidEntitlement;
        return paid
            ? new JournalPolicy(JournalTier.PAID, 6, 150_000, 300_000)
            : new JournalPolicy(JournalTier.FREE, 3, 50_000, 100_000);
    }

    public Instant cutoff(JournalPolicy policy, Instant now) {
        return now.atZone(ZoneOffset.UTC).minusYears(policy.historyYears()).toInstant();
    }

    public enum JournalTier {
        FREE,
        PAID
    }

    public record JournalPolicy(
        JournalTier tier,
        int historyYears,
        int maxFills,
        int maxLedgerEvents
    ) {
    }
}
