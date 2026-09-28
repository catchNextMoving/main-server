package wcwdfu.weasel.search.api;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse;
import wcwdfu.weasel.search.api.response.ChartSearchEngineVersionsResponse;
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService;
import wcwdfu.weasel.search.service.ChartSearchQueryService;
import wcwdfu.weasel.search.service.ChartSearchStreamService;
import wcwdfu.weasel.user.account.service.UserAccountService;

@RestController
@RequestMapping("/api/v1/chart-search")
public class ChartSearchController {

    private final ChartSearchQueryService queryService;
    private final ChartSearchStreamService streamService;
    private final UserAccountService userAccountService;
    private final SearchEngineAvailabilityService engineAvailabilityService;

    public ChartSearchController(
        ChartSearchQueryService queryService,
        ChartSearchStreamService streamService,
        UserAccountService userAccountService,
        SearchEngineAvailabilityService engineAvailabilityService
    ) {
        this.queryService = queryService;
        this.streamService = streamService;
        this.userAccountService = userAccountService;
        this.engineAvailabilityService = engineAvailabilityService;
    }

    @GetMapping("/engine-versions")
    public ChartSearchEngineVersionsResponse engineVersions(@AuthenticationPrincipal OAuth2User principal) {
        var user = userAccountService.getByGoogleSubOrThrow(googleSub(principal));
        var versions = engineAvailabilityService.selectableEngines(user).stream()
            .map(engine -> new ChartSearchEngineVersionsResponse.EngineVersion(
                engine.engineId(),
                engine.displayName(),
                engine.ready()
            ))
            .toList();
        return new ChartSearchEngineVersionsResponse(engineAvailabilityService.defaultEngineId(), versions);
    }

    @GetMapping("/requests/{requestId}")
    public ChartSearchStatusResponse requestStatus(
        @AuthenticationPrincipal OAuth2User principal,
        @PathVariable Long requestId
    ) {
        return queryService.requestStatus(googleSub(principal), requestId);
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(
        @AuthenticationPrincipal OAuth2User principal,
        @RequestParam Long threadId,
        @RequestHeader(name = "Last-Event-ID", required = false) String lastEventId
    ) {
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
            .header("X-Accel-Buffering", "no")
            .body(streamService.subscribe(googleSub(principal), threadId, lastEventId));
    }

    private String googleSub(OAuth2User principal) {
        return principal.getAttribute("sub");
    }
}
