package wcwdfu.weasel.tradingjournal.api;

import java.time.Instant;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.service.TradingJournalQueryService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalSyncService;
import wcwdfu.weasel.user.account.service.UserAccountService;

@RestController
@RequestMapping("/api/v1/trading-journal")
@ConditionalOnProperty(name = "app.trading-journal.enabled", havingValue = "true", matchIfMissing = true)
public class TradingJournalController {

    private final UserAccountService userAccountService;
    private final TradingJournalRepository repository;
    private final TradingJournalSyncService syncService;
    private final TradingJournalQueryService queryService;

    public TradingJournalController(
        UserAccountService userAccountService,
        TradingJournalRepository repository,
        TradingJournalSyncService syncService,
        TradingJournalQueryService queryService
    ) {
        this.userAccountService = userAccountService;
        this.repository = repository;
        this.syncService = syncService;
        this.queryService = queryService;
    }

    @PostMapping("/connection")
    @ResponseStatus(HttpStatus.CREATED)
    public TradingJournalResponses.Connection connect(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestBody TradingJournalRequests.Connect request
    ) {
        long userId = userId(principal);
        syncService.connect(userId, request.apiKey(), request.apiSecret());
        return queryService.connection(userId);
    }

    @GetMapping("/connection")
    public TradingJournalResponses.Connection connection(@AuthenticationPrincipal OAuth2User principal) {
        return queryService.connection(userId(principal));
    }

    @DeleteMapping("/connection")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnect(@AuthenticationPrincipal OAuth2User principal) {
        repository.disableConnection(userId(principal));
    }

    @PostMapping("/sync")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TradingJournalResponses.Sync sync(@AuthenticationPrincipal OAuth2User principal) {
        long userId = userId(principal);
        UUID syncId = syncService.start(userId, Instant.now());
        return queryService.job(userId, syncId);
    }

    @GetMapping("/sync/{syncId}")
    public TradingJournalResponses.Sync syncStatus(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable UUID syncId
    ) {
        return queryService.job(userId(principal), syncId);
    }

    @PostMapping("/sync/history")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TradingJournalResponses.Sync retryHistory(@AuthenticationPrincipal OAuth2User principal) {
        long userId = userId(principal);
        UUID syncId = syncService.retryHistory(userId, Instant.now());
        return queryService.job(userId, syncId);
    }

    @GetMapping("/episodes")
    public TradingJournalResponses.EpisodeCollection episodes(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false) Long from,
        @RequestParam(required = false) Long to,
        @RequestParam(required = false) Integer limit,
        @RequestParam(required = false) String cursor,
        @RequestParam(required = false) Integer page,
        @RequestParam(required = false) Integer size,
        @RequestParam(required = false) String symbol,
        @RequestParam(required = false) String positionSide,
        @RequestParam(required = false) String outcome,
        @RequestParam(required = false) Boolean important,
        @RequestParam(required = false) String visibility,
        @RequestParam(defaultValue = "false") boolean includePreview
    ) {
        return queryService.episodes(
            userId(principal), from, to, limit, cursor, page, size, symbol, positionSide, outcome,
            important, visibility, includePreview
        );
    }

    @GetMapping("/episodes/calendar")
    public TradingJournalResponses.EpisodeCalendar episodeCalendar(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam int year,
        @RequestParam(required = false) String symbol,
        @RequestParam(required = false) String positionSide,
        @RequestParam(required = false) String outcome,
        @RequestParam(required = false) Boolean important,
        @RequestParam(required = false) String visibility,
        @RequestParam(defaultValue = "Asia/Seoul") String groupTimeZone
    ) {
        return queryService.episodeCalendar(
            userId(principal), year, symbol, positionSide, outcome, important, visibility, groupTimeZone
        );
    }

    @GetMapping("/episodes/hidden-counts")
    public TradingJournalResponses.HiddenEpisodeCounts hiddenEpisodeCounts(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false) Long from,
        @RequestParam(required = false) Long to,
        @RequestParam(required = false) String symbol,
        @RequestParam(required = false) String positionSide,
        @RequestParam(required = false) String outcome,
        @RequestParam(required = false) Boolean important,
        @RequestParam(defaultValue = "Asia/Seoul") String groupTimeZone
    ) {
        return queryService.hiddenEpisodeCounts(
            userId(principal), from, to, symbol, positionSide, outcome, important, groupTimeZone
        );
    }

    @GetMapping("/ledger")
    public TradingJournalResponses.LedgerCollection ledger(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false) Long from,
        @RequestParam(required = false) Long to,
        @RequestParam(required = false) Integer limit,
        @RequestParam(required = false) String cursor,
        @RequestParam(required = false) Integer page,
        @RequestParam(required = false) Integer size,
        @RequestParam(required = false) String eventType
    ) {
        return queryService.ledger(userId(principal), from, to, limit, cursor, page, size, eventType);
    }

    @GetMapping("/wallet-transactions")
    public TradingJournalResponses.WalletTransactionPage walletTransactions(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false) Long from,
        @RequestParam(required = false) Long to,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "10") int size,
        @RequestParam(required = false) String direction
    ) {
        return queryService.walletTransactions(userId(principal), from, to, page, size, direction);
    }

    @GetMapping("/episodes/{episodeId}")
    public TradingJournalResponses.EpisodeDetail detail(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable long episodeId,
        @RequestParam(defaultValue = "true") boolean includeEventCharts
    ) {
        return queryService.detail(userId(principal), episodeId, includeEventCharts);
    }

    @PatchMapping("/episodes/{episodeId}/memo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateMemo(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable long episodeId,
        @RequestBody TradingJournalRequests.UpdateMemo request
    ) {
        queryService.updateMemo(userId(principal), episodeId, request.memo());
    }

    @PatchMapping("/episodes/{episodeId}")
    public TradingJournalResponses.EpisodeState updateEpisodeState(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable long episodeId,
        @RequestBody TradingJournalRequests.UpdateEpisodeState request
    ) {
        return queryService.updateEpisodeState(
            userId(principal), episodeId, request.important(), request.hidden()
        );
    }

    @GetMapping("/summary")
    public TradingJournalResponses.Summary summary(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam(required = false) Long from,
        @RequestParam(required = false) Long to
    ) {
        return queryService.summary(userId(principal), from, to);
    }

    @GetMapping("/summary/symbols")
    public TradingJournalResponses.SymbolSummary symbolSummary(@AuthenticationPrincipal OAuth2User principal) {
        return queryService.symbolSummary(userId(principal));
    }

    private long userId(OAuth2User principal) {
        return userAccountService.getByGoogleSubOrThrow(principal.getAttribute("sub")).getId();
    }
}
