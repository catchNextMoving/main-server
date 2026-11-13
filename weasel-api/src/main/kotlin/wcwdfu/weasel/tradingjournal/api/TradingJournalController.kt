package wcwdfu.weasel.tradingjournal.api

import java.util.UUID
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.*
import wcwdfu.weasel.tradingjournal.api.TradingJournalRequests.*
import wcwdfu.weasel.tradingjournal.api.TradingJournalResponses.*
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService
import wcwdfu.weasel.tradingjournal.service.TradingJournalSyncService
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant
import java.util.*

@RestController
@RequestMapping("/api/v1/trading-journal")
@ConditionalOnProperty(name = ["app.trading-journal.enabled"], havingValue = "true", matchIfMissing = true)
class TradingJournalController(
    private val userAccountService: UserAccountService,
    private val repository: TradingJournalRepository,
    private val syncService: TradingJournalSyncService,
    private val queryService: TradingJournalQueryService
) {
    @PostMapping("/connection")
    @ResponseStatus(HttpStatus.CREATED)
    fun connect(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestBody request: Connect
    ): TradingJournalResponses.Connection? {
        val userId = userId(principal)
        syncService.connect(userId, request.apiKey, request.apiSecret)
        return queryService.connection(userId)
    }

    @GetMapping("/connection")
    fun connection(@AuthenticationPrincipal principal: OAuth2User): TradingJournalResponses.Connection? {
        return queryService.connection(userId(principal))
    }

    @DeleteMapping("/connection")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun disconnect(@AuthenticationPrincipal principal: OAuth2User) { repository.disableConnection(userId(principal)) }

    @PostMapping("/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun sync(@AuthenticationPrincipal principal: OAuth2User): TradingJournalResponses.Sync? {
        val userId = userId(principal)
        val syncId = syncService.start(userId, Instant.now())
        return queryService.job(userId, syncId)
    }

    @GetMapping("/sync/{syncId}")
    fun syncStatus(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable syncId: UUID?
    ): TradingJournalResponses.Sync? { return queryService.job(userId(principal), syncId) }

    @PostMapping("/sync/history")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun retryHistory(@AuthenticationPrincipal principal: OAuth2User): TradingJournalResponses.Sync? {
        val userId = userId(principal)
        val syncId = syncService.retryHistory(userId, Instant.now())
        return queryService.job(userId, syncId)
    }

    @GetMapping("/episodes")
    fun episodes(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam(required = false) from: Long?,
        @RequestParam(required = false) to: Long?,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false) page: Int?,
        @RequestParam(required = false) size: Int?,
        @RequestParam(required = false) symbol: String?,
        @RequestParam(required = false) positionSide: String?,
        @RequestParam(required = false) outcome: String?,
        @RequestParam(required = false) important: Boolean?,
        @RequestParam(required = false) visibility: String?,
        @RequestParam(defaultValue = "false") includePreview: Boolean
    ): EpisodeCollection? {
        return queryService.episodes(
            userId(principal), from, to, limit, cursor, page, size, symbol, positionSide, outcome,
            important, visibility, includePreview
        )
    }

    @GetMapping("/episodes/calendar")
    fun episodeCalendar(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam year: Int,
        @RequestParam(required = false) symbol: String?,
        @RequestParam(required = false) positionSide: String?,
        @RequestParam(required = false) outcome: String?,
        @RequestParam(required = false) important: Boolean?,
        @RequestParam(required = false) visibility: String?,
        @RequestParam(defaultValue = "Asia/Seoul") groupTimeZone: String?
    ): EpisodeCalendar? {
        return queryService.episodeCalendar(
            userId(principal), year, symbol, positionSide, outcome, important, visibility, groupTimeZone!!
        )
    }

    @GetMapping("/episodes/hidden-counts")
    fun hiddenEpisodeCounts(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam(required = false) from: Long?,
        @RequestParam(required = false) to: Long?,
        @RequestParam(required = false) symbol: String?,
        @RequestParam(required = false) positionSide: String?,
        @RequestParam(required = false) outcome: String?,
        @RequestParam(required = false) important: Boolean?,
        @RequestParam(defaultValue = "Asia/Seoul") groupTimeZone: String?
    ): HiddenEpisodeCounts? {
        return queryService.hiddenEpisodeCounts(
            userId(principal), from, to, symbol, positionSide, outcome, important, groupTimeZone!!
        )
    }

    @GetMapping("/ledger")
    fun ledger(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam(required = false) from: Long?,
        @RequestParam(required = false) to: Long?,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false) page: Int?,
        @RequestParam(required = false) size: Int?,
        @RequestParam(required = false) eventType: String?
    ): LedgerCollection? {
        return queryService.ledger(userId(principal), from, to, limit, cursor, page, size, eventType)
    }

    @GetMapping("/wallet-transactions")
    fun walletTransactions(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam(required = false) from: Long?,
        @RequestParam(required = false) to: Long?,
        @RequestParam(defaultValue = "1") page: Int,
        @RequestParam(defaultValue = "10") size: Int,
        @RequestParam(required = false) direction: String?
    ): WalletTransactionPage? {
        return queryService.walletTransactions(userId(principal), from, to, page, size, direction)
    }

    @GetMapping("/episodes/{episodeId}")
    fun detail(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable episodeId: Long,
        @RequestParam(defaultValue = "true") includeEventCharts: Boolean
    ): EpisodeDetail? { return queryService.detail(userId(principal), episodeId, includeEventCharts) }

    @PatchMapping("/episodes/{episodeId}/memo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateMemo(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable episodeId: Long,
        @RequestBody request: UpdateMemo
    ) { queryService.updateMemo(userId(principal), episodeId, request.memo) }

    @PatchMapping("/episodes/{episodeId}")
    fun updateEpisodeState(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable episodeId: Long,
        @RequestBody request: UpdateEpisodeState
    ): EpisodeState? {
        return queryService.updateEpisodeState(
            userId(principal), episodeId, request.important, request.hidden
        )
    }

    @GetMapping("/summary")
    fun summary(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam(required = false) from: Long?,
        @RequestParam(required = false) to: Long?
    ): TradingJournalResponses.Summary? { return queryService.summary(userId(principal), from, to) }

    @GetMapping("/summary/symbols")
    fun symbolSummary(@AuthenticationPrincipal principal: OAuth2User): SymbolSummary? {
        return queryService.symbolSummary(userId(principal))
    }

    private fun userId(principal: OAuth2User): Long {
        return requireNotNull(userAccountService.getByGoogleSubOrThrow(principal.getAttribute<String>("sub")).id)
    }
}
