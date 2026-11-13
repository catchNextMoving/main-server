package wcwdfu.weasel.search.api

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.*
import org.springframework.web.multipart.MultipartFile
import org.springframework.web.multipart.MultipartHttpServletRequest
import org.springframework.web.util.WebUtils
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.api.response.GuestChartSearchResponse
import wcwdfu.weasel.search.config.GuestSearchProperties
import wcwdfu.weasel.search.service.GuestChartSearchService
import wcwdfu.weasel.search.service.GuestSearchIdentity

@RestController
@RequestMapping("/api/v1/public/chart-search")
class GuestChartSearchController(
    private val search: GuestChartSearchService,
    private val identity: GuestSearchIdentity,
    private val properties: GuestSearchProperties
) {
    @GetMapping("/session")
    fun session(request: HttpServletRequest?, response: HttpServletResponse): SessionResponse {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        identity.initialize(request!!, response)
        return SessionResponse(
            properties.cookieMaxRequests, properties.ipMaxRequests, properties.windowSeconds,
            properties.timeoutSeconds, properties.maxImageBytes, properties.maxPixelCount
        )
    }

    @PostMapping(consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun search(
        @RequestPart("image") image: MultipartFile,
        request: HttpServletRequest, response: HttpServletResponse
    ): GuestChartSearchResponse? {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store")
        val multipart =
            WebUtils.getNativeRequest<MultipartHttpServletRequest>(request, MultipartHttpServletRequest::class.java)
        if (multipart == null || multipart.getMultiFileMap().values.stream()
                .mapToInt { obj: MutableList<MultipartFile>? -> obj!!.size }.sum() != 1
        ) {
            throw ChatApiException(
                HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST",
                "Upload exactly one image.",
                java.util.Map.of<String, Any?>()
            )
        }
        return search.search(identity.resolve(request), image)
    }

    @kotlin.jvm.JvmRecord
    data class SessionResponse(
        val cookieMaxRequests: Int, val ipMaxRequests: Int, val windowSeconds: Long,
        val timeoutSeconds: Long, val maxImageBytes: Long, val maxPixelCount: Long
    )
}
