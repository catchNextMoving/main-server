package wcwdfu.weasel.admin.tradingjournal.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController.EntitlementResponse;
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController.Limits;
import wcwdfu.weasel.admin.tradingjournal.api.AdminTradingJournalEntitlementController.UpdateEntitlementRequest;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.JournalEntitlementRecord;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Service
public class AdminTradingJournalEntitlementService {

    private final UserAccountService userAccountService;
    private final TradingJournalRepository repository;
    private final TradingJournalPolicyService policyService;
    private final Clock clock;

    public AdminTradingJournalEntitlementService(
        UserAccountService userAccountService,
        TradingJournalRepository repository,
        TradingJournalPolicyService policyService,
        Clock clock
    ) {
        this.userAccountService = userAccountService;
        this.repository = repository;
        this.policyService = policyService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public EntitlementResponse get(OAuth2User principal, long userId) {
        requireAdmin(principal);
        requireTarget(userId);
        return response(userId, repository.findJournalEntitlement(userId).orElse(null));
    }

    @Transactional
    public EntitlementResponse update(OAuth2User principal, long userId, UpdateEntitlementRequest request) {
        UserAccount actor = requireAdmin(principal);
        requireTarget(userId);
        if (request == null || request.tier() == null) invalid("tier is required.");
        String tier = request.tier().trim().toUpperCase(Locale.ROOT);
        if (!"FREE".equals(tier) && !"PAID".equals(tier)) invalid("tier must be FREE or PAID.");
        Instant validFrom = request.validFrom() == null ? clock.instant() : request.validFrom();
        if (request.validUntil() != null && !validFrom.isBefore(request.validUntil())) {
            invalid("validUntil must be after validFrom.");
        }
        String source = request.source() == null || request.source().isBlank()
            ? "MANUAL_ADMIN"
            : request.source().trim().toUpperCase(Locale.ROOT);
        if (source.length() > 40) invalid("source must be at most 40 characters.");
        JournalEntitlementRecord entitlement = repository.upsertJournalEntitlement(
            userId, tier, validFrom, request.validUntil(), source, actor.getId()
        );
        return response(userId, entitlement);
    }

    private EntitlementResponse response(long userId, JournalEntitlementRecord entitlement) {
        var policy = policyService.resolve(userId);
        return new EntitlementResponse(
            userId,
            entitlement == null ? null : entitlement.tier(),
            entitlement == null ? null : entitlement.validFrom(),
            entitlement == null ? null : entitlement.validUntil(),
            entitlement == null ? null : entitlement.source(),
            entitlement == null ? null : entitlement.updatedByUserAccountId(),
            entitlement == null ? null : entitlement.updatedAt(),
            policy.tier().name(),
            new Limits(policy.historyYears(), policy.maxFills(), policy.maxLedgerEvents())
        );
    }

    private UserAccount requireAdmin(OAuth2User principal) {
        if (principal == null || principal.getAttribute("sub") == null) {
            throw new TradingJournalApiException(
                HttpStatus.UNAUTHORIZED, "ADMIN_AUTHENTICATION_REQUIRED", "Authentication is required."
            );
        }
        UserAccount actor = userAccountService.getByGoogleSubOrThrow(principal.getAttribute("sub"));
        if (actor.getRole() != UserRole.ADMIN) {
            throw new TradingJournalApiException(
                HttpStatus.FORBIDDEN, "ADMIN_PERMISSION_REQUIRED", "Administrator permission is required."
            );
        }
        return actor;
    }

    private void requireTarget(long userId) {
        if (repository.findUserRole(userId).isEmpty()) {
            throw new TradingJournalApiException(
                HttpStatus.NOT_FOUND,
                "TRADING_JOURNAL_USER_NOT_FOUND",
                "User account was not found.",
                Map.of("userId", userId),
                null
            );
        }
    }

    private void invalid(String message) {
        throw new TradingJournalApiException(
            HttpStatus.BAD_REQUEST, "TRADING_JOURNAL_ENTITLEMENT_INVALID", message
        );
    }
}
