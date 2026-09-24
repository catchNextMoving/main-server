package wcwdfu.weasel.tradingjournal.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord;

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
