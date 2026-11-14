package wcwdfu.weasel.search.service

import wcwdfu.weasel.search.infra.SearchEngineClient
import wcwdfu.weasel.search.infra.SearchEngineRequestException
import wcwdfu.weasel.search.infra.SearchEngineResultsRequest
import wcwdfu.weasel.search.infra.SearchEngineSearchRequest
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import org.mockito.Mockito
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockMultipartFile
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import wcwdfu.weasel.search.config.GuestSearchProperties
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions
import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import wcwdfu.weasel.search.infra.*
import wcwdfu.weasel.user.account.domain.AccountTier
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.function.Consumer
import javax.imageio.ImageIO

class GuestChartSearchServiceTest {
    private val admission: GuestSearchAdmissionPolicy =
        Mockito.mock<GuestSearchAdmissionPolicy>(GuestSearchAdmissionPolicy::class.java)
    private val engine: SearchEngineClient = Mockito.mock<SearchEngineClient>(SearchEngineClient::class.java)
    private val availability: SearchEngineAvailabilityService =
        Mockito.mock<SearchEngineAvailabilityService>(SearchEngineAvailabilityService::class.java)
    private val properties = GuestSearchProperties(
        10, 10, 3600, 2, 120,
        "test", "", false, 8388608, 16000000
    )
    private val service = GuestChartSearchService(admission, properties, engine, availability)
    private val identity = GuestSearchIdentity.Identity("cookie", "ip")
    private val permit = GuestSearchAdmissionPolicy.Permit("guest-test", identity)
    private val pattern = ChartSearchInputPattern(
        "crypto", "binance", "BTCUSDT", "BINANCE",
        "1h", "spot", "BINANCE", 3, 0.9, "image", mutableListOf<Any?>(1, 2, 3)
    )

    @Test
    fun nullableWarningElementsKeepImageReplacementChargeable() {
        val response = JsonMapper.builder().findAndAddModules().build().readValue(
            """{"status":"needs_clarification","request_id":"guest-test","warnings":[null,{"code":"image_replacement_required"},null],"missing_fields":["image"]}""",
            SearchEngineSearchResponse::class.java
        )
        org.mockito.kotlin.whenever(engine.inputPatternOnce(
            org.mockito.kotlin.any(), org.mockito.kotlin.any(), org.mockito.kotlin.any(), org.mockito.kotlin.any()
        )).thenReturn(response)

        val result = service.search(identity, image())

        Assertions.assertThat(result.status).isEqualTo("NEEDS_INPUT")
        Assertions.assertThat(result.errorCode).isEqualTo("IMAGE_REPLACEMENT_REQUIRED")
        Assertions.assertThat(result.warnings).isEqualTo(listOf(mapOf("code" to "image_replacement_required")))
        Mockito.verify(admission).finish(permit, false)
        Mockito.verify(engine, Mockito.never()).resultsOnce(org.mockito.kotlin.any(), org.mockito.kotlin.any())
    }

    @BeforeEach
    fun setUp() {
        org.mockito.kotlin.whenever(admission.acquire(identity)).thenReturn(permit)
        org.mockito.kotlin.whenever(availability.defaultEngineId()).thenReturn("v1")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun passesOriginalImageAndEffectiveOptionsWithoutChatOrAccountReferences() {
        val options = SearchEngineSearchRequest.forGuest("guest-test", "v1").searchOptions
        val context = java.util.Map.of<String, Any?>("effectiveSearchOptionsHash", "hash", "opaque", "keep")
        org.mockito.kotlin.whenever(
            engine.inputPatternOnce(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(
            SearchEngineSearchResponse(
                "ok",
                "guest-test",
                null,
                null,
                pattern,
                null,
                context,
                options,
                "hash",
                null,
                null,
                mutableListOf<SearchEngineSearchResponse.Warning>(),
                mutableListOf<String>(),
                mutableListOf<SearchEngineSearchResponse.Result>()
            )
        )
        org.mockito.kotlin.whenever(
            engine.resultsOnce(
                org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(
            response(
                "ok", null,
                java.util.Map.of<String, Any?>(
                    "resultCount", 1, "results", java.util.List.of<MutableMap<String, MutableMap<String, String>>?>(
                        java.util.Map.of<String?, MutableMap<String, String>?>(
                            "candidateListing", java.util.Map.of<String, String>("listingId", "1"),
                            "chartTarget", java.util.Map.of<String, String>("listingId", "1")
                        )
                    )
                )
            )
        )
        val file = image()

        val result = service.search(identity, file)

        Assertions.assertThat(result.status).isEqualTo("SUCCEEDED")
        Assertions.assertThat<ChartSearchInputPattern?>(result.inputPattern).isEqualTo(pattern)
        val request =
            org.mockito.kotlin.argumentCaptor<SearchEngineSearchRequest>()
        val content = org.mockito.kotlin.argumentCaptor<StoredChatAttachmentContent>()
        val timeout = org.mockito.kotlin.argumentCaptor<Duration>()
        Mockito.verify<SearchEngineClient>(engine).inputPatternOnce(
            request.capture(),
            org.mockito.kotlin.eq("chart.png"),
            content.capture(),
            timeout.capture()
        )
        Assertions.assertThat(content.lastValue.resource!!.getContentAsByteArray()).isEqualTo(file.getBytes())
        Assertions.assertThat<AccountTier?>(request.lastValue.accountTier).isEqualTo(AccountTier.FREE)
        Assertions.assertThat(request.lastValue.threadId).isNull()
        Assertions.assertThat(request.lastValue.userMessageId).isNull()
        Assertions.assertThat(request.lastValue.imageRef).isNull()
        Assertions.assertThat(request.lastValue.searchOptions!!.topK).isEqualTo(20)
        Assertions.assertThat(request.lastValue.searchOptions!!.filters!!.timeframeMode).isEqualTo("EXACT_TIMEFRAME")
        val resultsRequest =
            org.mockito.kotlin.argumentCaptor<SearchEngineResultsRequest>()
        Mockito.verify<SearchEngineClient>(engine)
            .resultsOnce(resultsRequest.capture(), org.mockito.kotlin.anyOrNull<Duration>())
        Assertions.assertThat<String?, Any?>(resultsRequest.lastValue.searchContext).isSameAs(context)
        Assertions.assertThat<ChartSearchEffectiveOptions?>(resultsRequest.lastValue.searchOptions).isSameAs(options)
        Assertions.assertThat(timeout.lastValue).isPositive().isLessThanOrEqualTo(properties.timeout())
        Mockito.verify<GuestSearchAdmissionPolicy>(admission).finish(permit, false)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun returnsNoMatchesAsACompletedBillableSearch() {
        org.mockito.kotlin.whenever(
            engine.inputPatternOnce(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(response("ok", pattern, null))
        org.mockito.kotlin.whenever(
            engine.resultsOnce(
                org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(
            response(
                "not_found",
                null,
                java.util.Map.of<String, Any?>("resultCount", 0, "results", mutableListOf<Any>())
            )
        )
        Assertions.assertThat(service.search(identity, image()).status).isEqualTo("NOT_FOUND")
        Mockito.verify<GuestSearchAdmissionPolicy>(admission).finish(permit, false)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun stopsBeforeResultsWhenImageReplacementIsRequiredAndDoesNotExposeDiagnosticMessages() {
        org.mockito.kotlin.whenever(
            engine.inputPatternOnce(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(
            SearchEngineSearchResponse(
                "needs_clarification", "guest-test", null, null, pattern, null, null, null, null,
                java.util.List.of<SearchEngineSearchResponse.Warning>(
                    SearchEngineSearchResponse.Warning(
                        "image_replacement_required",
                        "private diagnostic"
                    )
                ), mutableListOf<String>("image"), mutableListOf<SearchEngineSearchResponse.Result>()
            )
        )
        val result = service.search(identity, image())
        Assertions.assertThat(result.status).isEqualTo("NEEDS_INPUT")
        Assertions.assertThat(result.errorCode).isEqualTo("IMAGE_REPLACEMENT_REQUIRED")
        Assertions.assertThat<ChartSearchInputPattern?>(result.inputPattern).isNull()
        Assertions.assertThat<String?>(result.missingFields).containsExactly("image")
        Assertions.assertThat<MutableMap<String, Any?>?>(result.warnings)
            .containsExactly(java.util.Map.of<String, Any?>("code", "image_replacement_required"))
        Mockito.verify<SearchEngineClient>(engine, Mockito.never())
            .resultsOnce(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>(), org.mockito.kotlin.anyOrNull<Duration>())
        Mockito.verify<GuestSearchAdmissionPolicy>(admission).finish(permit, false)
    }

    @Test
    fun missingImageKeepsTheBadRequestAndRefundContract() {
        Assertions.assertThatThrownBy { service.search(identity, null) }
            .isInstanceOfSatisfying(ChatApiException::class.java) {
                Assertions.assertThat(it.status.value()).isEqualTo(400)
                Assertions.assertThat(it.code).isEqualTo("CHAT_INVALID_REQUEST")
            }
        Mockito.verify(admission).finish(permit, true)
        Mockito.verifyNoInteractions(engine)
    }

    @Test
    fun refundsInvalidImageBeforeCallingTheEngine() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            service.search(
                identity,
                MockMultipartFile("image", "x.png", "image/png", byteArrayOf(1, 2))
            )
        })
            .isInstanceOf(ChatApiException::class.java)
        Mockito.verify<SearchEngineClient>(engine, Mockito.never()).inputPatternOnce(
            org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>(),
            org.mockito.kotlin.anyOrNull<Duration>()
        )
        Mockito.verify<GuestSearchAdmissionPolicy>(admission).finish(permit, true)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun refundsEngineOutageAndDoesNotLeakDiagnosticText() {
        org.mockito.kotlin.whenever(
            engine.inputPatternOnce(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenThrow(
            SearchEngineRequestException.unavailable(
                IllegalStateException("secret")
            )
        )
        Assertions.assertThatThrownBy(ThrowingCallable { service.search(identity, image()) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { error: ChatApiException ->
                    Assertions.assertThat(error.code).isEqualTo("SEARCH_ENGINE_UNAVAILABLE")
                    Assertions.assertThat(error.message).doesNotContain("secret")
                })
        Mockito.verify<GuestSearchAdmissionPolicy>(admission).finish(permit, true)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rejectsMismatchedEffectiveOptionsBeforeResultsAndRefunds() {
        val options = SearchEngineSearchRequest.forGuest("guest-test", "v1").searchOptions
        org.mockito.kotlin.whenever(
            engine.inputPatternOnce(
                org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
                org.mockito.kotlin.anyOrNull<String>(),
                org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>(),
                org.mockito.kotlin.anyOrNull<Duration>()
            )
        ).thenReturn(
            SearchEngineSearchResponse(
                "ok",
                "guest-test",
                null,
                null,
                pattern,
                null,
                java.util.Map.of<String, Any?>("effectiveSearchOptionsHash", "other"),
                options,
                "hash",
                null,
                null,
                mutableListOf<SearchEngineSearchResponse.Warning>(),
                mutableListOf<String>(),
                mutableListOf<SearchEngineSearchResponse.Result>()
            )
        )
        Assertions.assertThatThrownBy(ThrowingCallable { service.search(identity, image()) })
            .isInstanceOf(ChatApiException::class.java)
        Mockito.verify<SearchEngineClient>(engine, Mockito.never())
            .resultsOnce(org.mockito.kotlin.anyOrNull<SearchEngineResultsRequest>(), org.mockito.kotlin.anyOrNull<Duration>())
        Mockito.verify<GuestSearchAdmissionPolicy>(admission).finish(permit, true)
    }

    @Test
    fun aRejectedAdmissionDoesNotCallTheEngineOrReleaseAnotherRequestsPermit() {
        org.mockito.kotlin.whenever(admission.acquire(identity)).thenThrow(
            ChatApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                "GUEST_SEARCH_RATE_LIMIT_EXCEEDED", "limit", java.util.Map.of<String, Any?>()
            )
        )
        Assertions.assertThatThrownBy(ThrowingCallable { service.search(identity, null) })
            .isInstanceOf(ChatApiException::class.java)
        Mockito.verify<SearchEngineClient>(engine, Mockito.never()).inputPatternOnce(
            org.mockito.kotlin.anyOrNull<SearchEngineSearchRequest>(),
            org.mockito.kotlin.anyOrNull<String>(),
            org.mockito.kotlin.anyOrNull<StoredChatAttachmentContent>(),
            org.mockito.kotlin.anyOrNull<Duration>()
        )
        Mockito.verify<GuestSearchAdmissionPolicy>(admission, Mockito.never()).finish(
            org.mockito.kotlin.anyOrNull<GuestSearchAdmissionPolicy.Permit>(),
            org.mockito.kotlin.any<Boolean>()
        )
    }

    private fun response(
        status: String?,
        pattern: ChartSearchInputPattern?,
        resultSet: MutableMap<String, Any?>?
    ): SearchEngineSearchResponse {
        return SearchEngineSearchResponse(
            status,
            "guest-test",
            null,
            null,
            pattern,
            resultSet,
            java.util.Map.of<String, Any?>("schemaVersion", "v1"),
            null,
            null,
            mutableListOf<SearchEngineSearchResponse.Warning>(),
            mutableListOf<String>(),
            mutableListOf<SearchEngineSearchResponse.Result>()
        )
    }

    @kotlin.Throws(Exception::class)
    private fun image(): MockMultipartFile {
        val output = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB), "png", output)
        return MockMultipartFile("image", "untrusted-name.jpg", "image/png", output.toByteArray())
    }
}
