package wcwdfu.weasel.admin.batch.api;

import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentBatchExecution;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecyclePage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary;
import wcwdfu.weasel.admin.batch.api.request.AdminManualDailyBatchRequest;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestSummary;
import wcwdfu.weasel.admin.batch.service.AdminActorResolver;
import wcwdfu.weasel.admin.batch.service.AdminBatchExecutionQueryService;
import wcwdfu.weasel.admin.batch.service.AdminBatchQueryService;
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleCategory;
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleEventType;
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleQueryService;
import wcwdfu.weasel.admin.batch.service.AdminSymbolRunStatusGroup;
import wcwdfu.weasel.admin.batch.service.AdminManualDailyBatchService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;

@RestController
@RequestMapping("/api/v1/admin/batch/binance")
public class AdminBatchController {

    private final AdminActorResolver actorResolver;
    private final AdminBatchQueryService queryService;
    private final AdminBatchExecutionQueryService executionQueryService;
    private final AdminSymbolLifecycleQueryService lifecycleQueryService;
    private final AdminManualDailyBatchService manualBatchService;

    public AdminBatchController(
        AdminActorResolver actorResolver,
        AdminBatchQueryService queryService,
        AdminBatchExecutionQueryService executionQueryService,
        AdminSymbolLifecycleQueryService lifecycleQueryService,
        AdminManualDailyBatchService manualBatchService
    ) {
        this.actorResolver = actorResolver;
        this.queryService = queryService;
        this.executionQueryService = executionQueryService;
        this.lifecycleQueryService = lifecycleQueryService;
        this.manualBatchService = manualBatchService;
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

    @GetMapping("/executions")
    public BatchExecutionPage executions(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate executedOn,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        actorResolver.requireAdmin(principal);
        return executionQueryService.executions(executedOn, page, size);
    }

    @GetMapping("/executions/current")
    public CurrentBatchExecution currentExecution(@AuthenticationPrincipal OAuth2User principal) {
        actorResolver.requireAdmin(principal);
        return executionQueryService.currentExecution();
    }

    @PostMapping("/manual-requests")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ManualBatchRequestSummary createManualRequest(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestBody AdminManualDailyBatchRequest request
    ) {
        return manualBatchService.create(request, actorResolver.requireAdmin(principal));
    }

    @GetMapping("/manual-requests")
    public ManualBatchRequestPage manualRequests(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        actorResolver.requireAdmin(principal);
        return manualBatchService.list(page, size);
    }

    @GetMapping("/manual-requests/{requestId}")
    public ManualBatchRequestSummary manualRequest(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long requestId
    ) {
        actorResolver.requireAdmin(principal);
        return manualBatchService.get(requestId);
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
        @RequestParam(required = false) AdminSymbolRunStatusGroup statusGroup,
        @RequestParam(required = false) String marketType,
        @RequestParam(required = false) String query,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "50") int size
    ) {
        actorResolver.requireAdmin(principal);
        return queryService.symbolRuns(runId, status, statusGroup, marketType, query, page, size);
    }

    @GetMapping("/symbol-runs/{symbolRunId}")
    public DailySymbolRunDetail symbolRun(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long symbolRunId
    ) {
        actorResolver.requireAdmin(principal);
        return queryService.symbolRun(symbolRunId);
    }

    @GetMapping("/symbol-lifecycle/current/summary")
    public SymbolLifecycleSummary lifecycleSummary(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "crypto") String assetClass,
        @RequestParam(defaultValue = "BINANCE") String exchange
    ) {
        actorResolver.requireAdmin(principal);
        return lifecycleQueryService.lifecycleSummary(assetClass, exchange);
    }

    @GetMapping("/symbol-lifecycle/current")
    public SymbolLifecyclePage lifecycle(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(defaultValue = "crypto") String assetClass,
        @RequestParam(defaultValue = "BINANCE") String exchange,
        @RequestParam(defaultValue = "ALL") AdminSymbolLifecycleCategory category,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "50") int size
    ) {
        actorResolver.requireAdmin(principal);
        return lifecycleQueryService.lifecycle(assetClass, exchange, category, page, size);
    }

    @GetMapping("/symbol-lifecycle/events/summary")
    public SymbolLifecycleEventSummary lifecycleEventSummary(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDay
    ) {
        actorResolver.requireAdmin(principal);
        return lifecycleQueryService.lifecycleEventSummary(targetDay);
    }

    @GetMapping("/symbol-lifecycle/events")
    public SymbolLifecycleEventPage lifecycleEvents(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate targetDay,
        @RequestParam(defaultValue = "ALL") AdminSymbolLifecycleEventType eventType,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size
    ) {
        actorResolver.requireAdmin(principal);
        return lifecycleQueryService.lifecycleEvents(targetDay, eventType, page, size);
    }
}
