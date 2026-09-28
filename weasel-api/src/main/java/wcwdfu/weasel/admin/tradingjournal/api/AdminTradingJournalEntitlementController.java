package wcwdfu.weasel.admin.tradingjournal.api;

import java.time.Instant;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.admin.tradingjournal.service.AdminTradingJournalEntitlementService;

@RestController
@RequestMapping("/api/v1/admin/trading-journal/users/{userId}/entitlement")
@ConditionalOnProperty(name = "app.trading-journal.enabled", havingValue = "true", matchIfMissing = true)
public class AdminTradingJournalEntitlementController {

    private final AdminTradingJournalEntitlementService service;

    public AdminTradingJournalEntitlementController(AdminTradingJournalEntitlementService service) {
        this.service = service;
    }

    @GetMapping
    public EntitlementResponse entitlement(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable long userId
    ) {
        return service.get(principal, userId);
    }

    @PutMapping
    public EntitlementResponse update(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable long userId,
        @RequestBody UpdateEntitlementRequest request
    ) {
        return service.update(principal, userId, request);
    }

    public record UpdateEntitlementRequest(
        String tier,
        Instant validFrom,
        Instant validUntil,
        String source
    ) {
    }

    public record EntitlementResponse(
        long userId,
        String configuredTier,
        Instant validFrom,
        Instant validUntil,
        String source,
        Long updatedByUserId,
        Instant updatedAt,
        String effectiveJournalTier,
        Limits limits
    ) {
    }

    public record Limits(int historyYears, int maxFills, int maxLedgerEvents) {
    }
}
