package wcwdfu.weasel.admin.batch.api

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentBatchExecution
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentJobExecutions
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunDetail
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailyRunPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunDetail
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.DailySymbolRunPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionDetail
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.ManualBatchRequestSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecyclePage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary
import wcwdfu.weasel.admin.batch.service.AdminActorResolver
import wcwdfu.weasel.admin.batch.service.AdminBatchExecutionQueryService
import wcwdfu.weasel.admin.batch.service.AdminBatchQueryService
import wcwdfu.weasel.admin.batch.service.AdminCommonBatchExecutionQueryService
import wcwdfu.weasel.admin.batch.service.AdminHistoricalRecoveryQueryService
import wcwdfu.weasel.admin.batch.service.AdminManualDailyBatchService
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleCategory
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleEventType
import wcwdfu.weasel.admin.batch.service.AdminSymbolLifecycleQueryService
import wcwdfu.weasel.admin.batch.service.AdminSymbolRunStatusGroup

import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.*
import wcwdfu.weasel.admin.batch.api.request.AdminManualDailyBatchRequest
import wcwdfu.weasel.admin.batch.api.request.AdminManualMonthlyRecoveryRequest
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.admin.batch.service.*
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import java.time.LocalDate

@RestController
@RequestMapping("/api/v1/admin/batch/binance")
class AdminBatchController(
    private val actorResolver: AdminActorResolver,
    private val queryService: AdminBatchQueryService,
    private val executionQueryService: AdminBatchExecutionQueryService,
    private val commonExecutionQueryService: AdminCommonBatchExecutionQueryService,
    private val historicalRecoveryQueryService: AdminHistoricalRecoveryQueryService,
    private val lifecycleQueryService: AdminSymbolLifecycleQueryService,
    private val manualBatchService: AdminManualDailyBatchService
) {
    @GetMapping("/runs")
    fun runs(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) targetDay: LocalDate?,
        @RequestParam(required = false) status: DailyMarketDataRunStatus?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "20") size: Int
    ): DailyRunPage? {
        actorResolver.requireAdmin(principal)
        return queryService.runs(targetDay, status, page, size)
    }

    @GetMapping("/executions")
    fun executions(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) executedOn: LocalDate?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "20") size: Int
    ): BatchExecutionPage? {
        actorResolver.requireAdmin(principal)
        return executionQueryService.executions(executedOn, page, size)
    }

    @GetMapping("/executions/current")
    fun currentExecution(@AuthenticationPrincipal principal: OAuth2User?): CurrentBatchExecution? {
        actorResolver.requireAdmin(principal)
        return executionQueryService.currentExecution()
    }

    @GetMapping("/job-executions")
    fun jobExecutions(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) executedOn: LocalDate?,
        @RequestParam(required = false) jobName: String?,
        @RequestParam(required = false) status: String?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "20") size: Int
    ): JobExecutionPage? {
        actorResolver.requireAdmin(principal)
        return commonExecutionQueryService.executions(executedOn, jobName, status, page, size)
    }

    @GetMapping("/job-executions/current")
    fun currentJobExecutions(@AuthenticationPrincipal principal: OAuth2User?): CurrentJobExecutions? {
        actorResolver.requireAdmin(principal)
        return commonExecutionQueryService.currentExecutions()
    }

    @GetMapping("/job-executions/{executionId}")
    fun jobExecution(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable executionId: Long
    ): JobExecutionDetail? {
        actorResolver.requireAdmin(principal)
        return commonExecutionQueryService.execution(executionId)
    }

    @GetMapping("/historical-recovery/tasks")
    fun historicalRecoveryTasks(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam targetMonth: String,
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) marketType: String?,
        @RequestParam(required = false) query: String?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "50") size: Int
    ): HistoricalRecoveryTaskPage? {
        actorResolver.requireAdmin(principal)
        return historicalRecoveryQueryService.tasks(
            targetMonth, status, marketType, query, page, size
        )
    }

    @GetMapping("/historical-recovery/tasks/{taskId}")
    fun historicalRecoveryTask(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable taskId: Long
    ): HistoricalRecoveryTaskSummary? {
        actorResolver.requireAdmin(principal)
        return historicalRecoveryQueryService.task(taskId)
    }

    @PostMapping("/manual-requests")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun createManualRequest(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestBody request: AdminManualDailyBatchRequest
    ): ManualBatchRequestSummary? { return manualBatchService.create(request, actorResolver.requireAdmin(principal)) }

    @PostMapping("/historical-recovery/manual-requests")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun createMonthlyRecoveryRequest(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestBody request: AdminManualMonthlyRecoveryRequest
    ): ManualBatchRequestSummary? {
        return manualBatchService.createMonthly(request, actorResolver.requireAdmin(principal))
    }

    @GetMapping("/manual-requests")
    fun manualRequests(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "20") size: Int
    ): ManualBatchRequestPage? {
        actorResolver.requireAdmin(principal)
        return manualBatchService.list(page, size)
    }

    @GetMapping("/manual-requests/{requestId}")
    fun manualRequest(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable requestId: Long?
    ): ManualBatchRequestSummary? {
        actorResolver.requireAdmin(principal)
        return manualBatchService.get(requestId!!)
    }

    @GetMapping("/runs/{runId}")
    fun run(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable runId: Long?
    ): DailyRunDetail? {
        actorResolver.requireAdmin(principal)
        return queryService.run(runId!!)
    }

    @GetMapping("/runs/{runId}/symbols")
    fun symbolRuns(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable runId: Long?,
        @RequestParam(required = false) status: DailyMarketDataRunStatus?,
        @RequestParam(required = false) statusGroup: AdminSymbolRunStatusGroup?,
        @RequestParam(required = false) marketType: String?,
        @RequestParam(required = false) query: String?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "50") size: Int
    ): DailySymbolRunPage? {
        actorResolver.requireAdmin(principal)
        return queryService.symbolRuns(runId!!, status, statusGroup, marketType, query, page, size)
    }

    @GetMapping("/symbol-runs/{symbolRunId}")
    fun symbolRun(
        @AuthenticationPrincipal principal: OAuth2User?,
        @PathVariable symbolRunId: Long?
    ): DailySymbolRunDetail? {
        actorResolver.requireAdmin(principal)
        return queryService.symbolRun(symbolRunId!!)
    }

    @GetMapping("/symbol-lifecycle/current/summary")
    fun lifecycleSummary(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "crypto") assetClass: String?,
        @RequestParam(defaultValue = "BINANCE") exchange: String?
    ): SymbolLifecycleSummary? {
        actorResolver.requireAdmin(principal)
        return lifecycleQueryService.lifecycleSummary(assetClass, exchange)
    }

    @GetMapping("/symbol-lifecycle/current")
    fun lifecycle(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(defaultValue = "crypto") assetClass: String?,
        @RequestParam(defaultValue = "BINANCE") exchange: String?,
        @RequestParam(defaultValue = "ALL") category: AdminSymbolLifecycleCategory?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "50") size: Int
    ): SymbolLifecyclePage? {
        actorResolver.requireAdmin(principal)
        return lifecycleQueryService.lifecycle(assetClass, exchange, category!!, page, size)
    }

    @GetMapping("/symbol-lifecycle/events/summary")
    fun lifecycleEventSummary(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) targetDay: LocalDate?
    ): SymbolLifecycleEventSummary? {
        actorResolver.requireAdmin(principal)
        return lifecycleQueryService.lifecycleEventSummary(targetDay)
    }

    @GetMapping("/symbol-lifecycle/events")
    fun lifecycleEvents(
        @AuthenticationPrincipal principal: OAuth2User?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) targetDay: LocalDate?,
        @RequestParam(defaultValue = "ALL") eventType: AdminSymbolLifecycleEventType?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "20") size: Int
    ): SymbolLifecycleEventPage? {
        actorResolver.requireAdmin(principal)
        return lifecycleQueryService.lifecycleEvents(targetDay, eventType!!, page, size)
    }
}
