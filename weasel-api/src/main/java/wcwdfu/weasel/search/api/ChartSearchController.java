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
import wcwdfu.weasel.search.service.ChartSearchQueryService;
import wcwdfu.weasel.search.service.ChartSearchStreamService;

@RestController
@RequestMapping("/api/v1/chart-search")
public class ChartSearchController {

    private final ChartSearchQueryService queryService;
    private final ChartSearchStreamService streamService;

    public ChartSearchController(
        ChartSearchQueryService queryService,
        ChartSearchStreamService streamService
    ) {
        this.queryService = queryService;
        this.streamService = streamService;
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
