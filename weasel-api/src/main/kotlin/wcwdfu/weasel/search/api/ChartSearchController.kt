package wcwdfu.weasel.search.api

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.web.bind.annotation.*
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import wcwdfu.weasel.search.api.response.ChartSearchEngineVersionsResponse
import wcwdfu.weasel.search.api.response.ChartSearchEngineVersionsResponse.EngineVersion
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse
import wcwdfu.weasel.search.infra.SearchEngineRegistryRepository.EngineDefinition
import wcwdfu.weasel.search.service.ChartSearchQueryService
import wcwdfu.weasel.search.service.ChartSearchStreamService
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService
import wcwdfu.weasel.user.account.service.UserAccountService

@RestController
@RequestMapping("/api/v1/chart-search")
class ChartSearchController(
    private val queryService: ChartSearchQueryService,
    private val streamService: ChartSearchStreamService,
    private val userAccountService: UserAccountService,
    private val engineAvailabilityService: SearchEngineAvailabilityService
) {
    @GetMapping("/engine-versions")
    fun engineVersions(@AuthenticationPrincipal principal: OAuth2User): ChartSearchEngineVersionsResponse {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub(principal))
        val versions = engineAvailabilityService.selectableEngines(user).stream()
            .map<EngineVersion> { engine: EngineDefinition ->
                EngineVersion(
                    engine.engineId,
                    engine.displayName,
                    engine.ready()
                )
            }
            .toList()
        return ChartSearchEngineVersionsResponse(engineAvailabilityService.defaultEngineId(), versions)
    }

    @GetMapping("/requests/{requestId}")
    fun requestStatus(
        @AuthenticationPrincipal principal: OAuth2User,
        @PathVariable requestId: Long?
    ): ChartSearchStatusResponse? { return queryService.requestStatus(googleSub(principal), requestId!!) }

    @GetMapping(path = ["/stream"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun stream(
        @AuthenticationPrincipal principal: OAuth2User,
        @RequestParam threadId: Long,
        @RequestHeader(name = "Last-Event-ID", required = false) lastEventId: String?
    ): ResponseEntity<SseEmitter> {
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
            .header("X-Accel-Buffering", "no")
            .body<SseEmitter>(streamService.subscribe(googleSub(principal), threadId, lastEventId))
    }

    private fun googleSub(principal: OAuth2User): String? { return principal.getAttribute<String>("sub") }
}
