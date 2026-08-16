package wcwdfu.weasel.admin.batch.api;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecyclePage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary;
import wcwdfu.weasel.admin.batch.service.AdminActorResolver;
import wcwdfu.weasel.admin.batch.service.AdminBatchQueryService;
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleCategory;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;

@RestController
@RequestMapping("/api/v1/admin/batch/binance")
public class AdminBatchController {

    private final AdminActorResolver actorResolver;
    private final AdminBatchQueryService queryService;

    public AdminBatchController(
        AdminActorResolver actorResolver,
        AdminBatchQueryService queryService
    ) {
        this.actorResolver = actorResolver;
        this.queryService = queryService;
    }

    @GetMapping("/runs")
    public DailyRunPage runs(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDay,
        @RequestParam(required = false) DailyMarketDataRunStatus status,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        actorResolver.requireAdmin(principal);
        return queryService.runs(targetDay, status, page, size);
    }

    @GetMapping("/runs/{runId}")
    public DailyRunDetail run(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long runId
    ) {
        actorResolver.requireAdmin(principal);
        return queryService.run(runId);
    }

    @GetMapping("/runs/{runId}/symbols")
    public DailySymbolRunPage symbolRuns(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long runId,
        @RequestParam(required = false) DailyMarketDataRunStatus status,
        @RequestParam(required = false) String marketType,
        @RequestParam(required = false) String query,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "50") int size
    ) {
        actorResolver.requireAdmin(principal);
        return queryService.symbolRuns(runId, status, marketType, query, page, size);
    }

    @GetMapping("/symbol-runs/{symbolRunId}")
    public DailySymbolRunDetail symbolRun(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long symbolRunId
    ) {
        actorResolver.requireAdmin(principal);
        return queryService.symbolRun(symbolRunId);
    }

    @GetMapping("/symbol-lifecycle/summary")
    public SymbolLifecycleSummary lifecycleSummary(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "crypto") String assetClass,
        @RequestParam(defaultValue = "BINANCE") String exchange,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate observedOn
    ) {
        actorResolver.requireAdmin(principal);
        return queryService.lifecycleSummary(assetClass, exchange, observedOn);
    }

    @GetMapping("/symbol-lifecycle")
    public SymbolLifecyclePage lifecycle(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "crypto") String assetClass,
        @RequestParam(defaultValue = "BINANCE") String exchange,
        @RequestParam AdminSymbolLifecycleCategory category,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate observedOn,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "50") int size
    ) {
        actorResolver.requireAdmin(principal);
        return queryService.lifecycle(assetClass, exchange, category, observedOn, page, size);
    }
}
