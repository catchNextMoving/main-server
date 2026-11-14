package wcwdfu.weasel.search

import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.search.service.ChartSearchAdmissionPolicy
import wcwdfu.weasel.search.service.ChartSearchChatService
import wcwdfu.weasel.search.service.ChartSearchJobLauncher
import wcwdfu.weasel.search.service.ChartSearchStreamService
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.chat.domain.*
import wcwdfu.weasel.chat.infra.ChatMessageRepository
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.chat.storage.StoredChatAttachment
import wcwdfu.weasel.chat.storage.StoredImageVariant
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity
import wcwdfu.weasel.search.config.ChartSearchExecutionProperties
import wcwdfu.weasel.search.domain.ChartSearchAssetScope
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.search.service.*
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountTierService
import java.time.Instant

class ChartSearchChatServiceTest {
    private val searchRequestRepository: ChartSearchRequestRepository = Mockito.mock<ChartSearchRequestRepository>(
        ChartSearchRequestRepository::class.java
    )
    private val messageRepository: ChatMessageRepository =
        Mockito.mock<ChatMessageRepository>(ChatMessageRepository::class.java)
    private val jobLauncher: ChartSearchJobLauncher? =
        Mockito.mock<ChartSearchJobLauncher>(ChartSearchJobLauncher::class.java)
    private val streamService: ChartSearchStreamService? =
        Mockito.mock<ChartSearchStreamService>(ChartSearchStreamService::class.java)
    private val admissionPolicy: ChartSearchAdmissionPolicy? =
        Mockito.mock<ChartSearchAdmissionPolicy>(ChartSearchAdmissionPolicy::class.java)
    private val accountTierService: UserAccountTierService = Mockito.mock<UserAccountTierService>(
        UserAccountTierService::class.java
    )
    private val engineAvailabilityService: SearchEngineAvailabilityService =
        Mockito.mock<SearchEngineAvailabilityService>(SearchEngineAvailabilityService::class.java)
    private val executionIdentity = ChartSearchExecutionIdentity()
    private val executionProperties = ChartSearchExecutionProperties(120, 100)

    init {
        Mockito.`when`(engineAvailabilityService.resolve(org.mockito.kotlin.any(), org.mockito.kotlin.anyOrNull())).thenReturn("v1")
    }

    @Test
    fun searchSettingsDefaultAssetScopeIsAnyAssetClass() {
        val service = ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher!!,
            streamService!!,
            admissionPolicy!!,
            accountTierService,
            executionIdentity,
            executionProperties,
            engineAvailabilityService
        )
        val user = user()
        val thread = thread(user)
        val userMessage = message(thread, user)
        val attachment = attachment(userMessage)
        stubSearchPersistence(100L, 200L)

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            null,
            java.util.List.of<ChatAttachment>(attachment),
            java.util.List.of<StoredChatAttachment>(storedAttachment())
        )

        val captor = org.mockito.kotlin.argumentCaptor<ChartSearchRequest>()
        Mockito.verify<ChartSearchRequestRepository>(searchRequestRepository)
            .saveAndFlush<ChartSearchRequest>(captor.capture())
        val request = captor.lastValue
        Assertions.assertThat<AccountTier?>(request.accountTier).isEqualTo(AccountTier.FREE)
        Assertions.assertThat<ChartSearchAssetScope?>(request.assetScope)
            .isEqualTo(ChartSearchAssetScope.ANY_ASSET_CLASS)
        Assertions.assertThat<String?, Any?>(request.searchSettingsJson)
            .containsEntry("assetScope", "ANY_ASSET_CLASS")
        Assertions.assertThat<String?, Any?>(request.searchSettingsJson)
            .containsEntry("searchProfile", "fixed_window")
        Assertions.assertThat<String?, Any?>(request.searchSettingsJson).containsEntry("productFormScope", "ANY")
        Assertions.assertThat<String?, Any?>(request.analysisImageJson)
            .containsEntry("storageKey", "analysis-images/test/analysis.jpg")
        Assertions.assertThat<ChartSearchRequestStatus?>(request.status)
            .isEqualTo(ChartSearchRequestStatus.PENDING)
        Assertions.assertThat(request.executionOwner).isEqualTo(executionIdentity.ownerId())
        Assertions.assertThat(request.leaseExpiresAt).isNotNull()
        val messageCaptor = org.mockito.kotlin.argumentCaptor<ChatMessage>()
        Mockito.verify<ChatMessageRepository>(messageRepository).saveAndFlush<ChatMessage>(messageCaptor.capture())
        Assertions.assertThat<String?, Any?>(messageCaptor.lastValue.contentJson)
            .containsEntry("status", "RUNNING")
            .containsEntry("stage", "REQUEST_ACCEPTED")
            .containsEntry("searchEngineVersion", "v1")
            .containsEntry("inputPattern", null)
            .containsEntry("resultSet", null)
        Mockito.verify<ChartSearchAdmissionPolicy>(admissionPolicy).assertCanStart(1L, 10L)
        Mockito.verify<ChartSearchJobLauncher>(jobLauncher).launch(100L)
    }

    @Test
    fun searchSettingsAcceptsFixedWindowSearchProfile() {
        val service = ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher!!,
            streamService!!,
            admissionPolicy!!,
            accountTierService,
            executionIdentity,
            executionProperties,
            engineAvailabilityService
        )
        val user = user()
        val thread = thread(user)
        val userMessage = message(thread, user)
        val attachment = attachment(userMessage)
        stubSearchPersistence(101L, 201L)

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            java.util.Map.of<String, Any?>(
                "searchPreferences", java.util.Map.of<String, String>(
                    "searchProfile", "fixed_window",
                    "productFormScope", "SAME_PRODUCT_FORM"
                )
            ),
            java.util.List.of<ChatAttachment>(attachment),
            java.util.List.of<StoredChatAttachment>(storedAttachment())
        )

        val captor = org.mockito.kotlin.argumentCaptor<ChartSearchRequest>()
        Mockito.verify<ChartSearchRequestRepository>(searchRequestRepository)
            .saveAndFlush<ChartSearchRequest>(captor.capture())
        Assertions.assertThat<String?, Any?>(captor.lastValue.searchSettingsJson)
            .containsEntry("searchProfile", "fixed_window")
        Assertions.assertThat<String?, Any?>(captor.lastValue.searchSettingsJson)
            .containsEntry("instrumentTypeScope", "ANY")
            .containsEntry("productFormScope", "SAME_PRODUCT_FORM")
        Mockito.verify<ChartSearchJobLauncher>(jobLauncher).launch(101L)
    }

    @Test
    fun searchSettingsPreserveKnownSourceChartForInitialEngineRequest() {
        val service = ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher!!,
            streamService!!,
            admissionPolicy!!,
            accountTierService,
            executionIdentity,
            executionProperties,
            engineAvailabilityService
        )
        val user = user()
        val thread = thread(user)
        val userMessage = message(thread, user)
        val attachment = attachment(userMessage)
        stubSearchPersistence(103L, 203L)
        val sourceChart = sourceChart()

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "",
            java.util.Map.of<String, Any?>("sourceChart", sourceChart),
            java.util.List.of<ChatAttachment>(attachment),
            java.util.List.of<StoredChatAttachment>(storedAttachment())
        )

        val captor = org.mockito.kotlin.argumentCaptor<ChartSearchRequest>()
        Mockito.verify<ChartSearchRequestRepository>(searchRequestRepository)
            .saveAndFlush<ChartSearchRequest>(captor.capture())
        Assertions.assertThat<String?, Any?>(captor.lastValue.searchSettingsJson)
            .containsEntry("sourceChart", sourceChart)
        Mockito.verify<ChartSearchJobLauncher>(jobLauncher).launch(103L)
    }

    @Test
    fun searchSettingsRejectsUnsupportedSearchProfile() {
        val service = ChartSearchChatService(
            searchRequestRepository,
            messageRepository,
            jobLauncher!!,
            streamService!!,
            admissionPolicy!!,
            accountTierService,
            executionIdentity,
            executionProperties,
            engineAvailabilityService
        )
        val user = user()
        val thread = thread(user)
        val userMessage = message(thread, user)
        val attachment = attachment(userMessage)
        stubSearchPersistence(102L, 202L)

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.createAssistantMessageIfSearch(
                user,
                thread,
                userMessage,
                "",
                java.util.Map.of<String, Any?>("searchPreferences", java.util.Map.of<String, String>("searchProfile", "multi_scale")),
                java.util.List.of<ChatAttachment>(attachment),
                java.util.List.of<StoredChatAttachment>(storedAttachment())
            )
        })
            .isInstanceOf(ChatApiException::class.java)
            .hasMessage("Unsupported searchProfile. Supported values: fixed_window.")
            .satisfies({ exception: Throwable ->
                val apiException = exception as ChatApiException
                Assertions.assertThat(apiException.code).isEqualTo("CHAT_SEARCH_INVALID_PREFERENCE")
                Assertions.assertThat<String?, Any?>(apiException.details).containsEntry("field", "searchProfile")
                Assertions.assertThat<String?, Any?>(apiException.details).containsEntry("value", "multi_scale")
            })
    }

    @ParameterizedTest
    @EnumSource(AccountTier::class)
    fun capturesServerResolvedTierInsteadOfClientSuppliedTier(tier: AccountTier?) {
        val service = ChartSearchChatService(
            searchRequestRepository, messageRepository, jobLauncher!!, streamService!!,
            admissionPolicy!!, accountTierService, executionIdentity, executionProperties, engineAvailabilityService
        )
        val user = user()
        val thread = thread(user)
        val userMessage = message(thread, user)
        stubSearchPersistence(100L, 200L)
        org.mockito.kotlin.whenever(accountTierService.resolve(1L)).thenReturn(tier)
        val forgedTier = if (tier == AccountTier.FREE) "PAID" else "FREE"

        service.createAssistantMessageIfSearch(
            user, thread, userMessage, "find similar patterns",
            java.util.Map.of<String, Any?>(
                "account_tier", forgedTier, "accountTier", forgedTier,
                "searchPreferences", java.util.Map.of<String, String>("account_tier", forgedTier, "accountTier", forgedTier)
            ),
            java.util.List.of<ChatAttachment>(attachment(userMessage)), java.util.List.of<StoredChatAttachment>(storedAttachment())
        )

        val captor = org.mockito.kotlin.argumentCaptor<ChartSearchRequest>()
        Mockito.verify<ChartSearchRequestRepository>(searchRequestRepository)
            .saveAndFlush<ChartSearchRequest>(captor.capture())
        Assertions.assertThat<AccountTier?>(captor.lastValue.accountTier).isEqualTo(tier)
        Assertions.assertThat<String?, Any?>(captor.lastValue.searchSettingsJson)
            .doesNotContainKeys("account_tier", "accountTier")
        Mockito.verify<UserAccountTierService>(accountTierService).resolve(1L)
    }

    @Test
    fun persistsServerAuthorizedEngineForTheWholeSearchLifecycle() {
        val service = ChartSearchChatService(
            searchRequestRepository, messageRepository, jobLauncher!!, streamService!!,
            admissionPolicy!!, accountTierService, executionIdentity, executionProperties, engineAvailabilityService
        )
        val user = user()
        val thread = thread(user)
        val userMessage = message(thread, user)
        stubSearchPersistence(104L, 204L)
        org.mockito.kotlin.whenever(
            engineAvailabilityService.resolve(
                user,
                "candidate"
            )
        ).thenReturn("candidate")

        service.createAssistantMessageIfSearch(
            user,
            thread,
            userMessage,
            "find similar patterns",
            java.util.Map.of<String, Any?>("searchPreferences", java.util.Map.of<String, String>("searchEngineVersion", "candidate")),
            java.util.List.of<ChatAttachment>(attachment(userMessage)),
            java.util.List.of<StoredChatAttachment>(storedAttachment())
        )

        val captor = org.mockito.kotlin.argumentCaptor<ChartSearchRequest>()
        Mockito.verify<ChartSearchRequestRepository>(searchRequestRepository)
            .saveAndFlush<ChartSearchRequest>(captor.capture())
        Assertions.assertThat(captor.lastValue.searchEngineId).isEqualTo("candidate")
        Assertions.assertThat<String?, Any?>(captor.lastValue.searchSettingsJson)
            .containsEntry("searchEngineVersion", "candidate")
    }

    private fun stubSearchPersistence(requestId: Long, assistantMessageId: Long) {
        org.mockito.kotlin.whenever(accountTierService.resolve(1L)).thenReturn(AccountTier.FREE)
        org.mockito.kotlin.whenever(
            searchRequestRepository.saveAndFlush<ChartSearchRequest>(
                org.mockito.kotlin.any<ChartSearchRequest>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val request = invocation.getArgument<ChartSearchRequest?>(0)
            ReflectionTestUtils.setField(request, "id", requestId)
            request
        })
        org.mockito.kotlin.whenever(
            messageRepository.saveAndFlush<ChatMessage>(
                org.mockito.kotlin.any<ChatMessage>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val assistantMessage = invocation.getArgument<ChatMessage?>(0)
            ReflectionTestUtils.setField(assistantMessage, "id", assistantMessageId)
            ReflectionTestUtils.setField(assistantMessage, "createdAt", Instant.parse("2026-06-13T00:00:00Z"))
            assistantMessage
        })
    }

    private fun sourceChart(): MutableMap<String, Any?> {
        val sourceChart: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        sourceChart.put("sourceType", "image")
        sourceChart.put("assetClass", "stock")
        sourceChart.put("instrumentName", "온코닉테라퓨틱스")
        sourceChart.put("symbol", null)
        sourceChart.put("exchange", "KRX")
        sourceChart.put("interval", "1d")
        sourceChart.put(
            "dateRange", java.util.Map.of<String, String>(
                "start_time", "2025-08-07T00:00:00+09:00",
                "end_time", "2026-08-06T00:00:00+09:00"
            )
        )
        return sourceChart
    }

    private fun user(): UserAccount {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", 1L)
        return user
    }

    private fun thread(user: UserAccount?): ChatThread {
        val thread = ChatThread(user, "thread")
        ReflectionTestUtils.setField(thread, "id", 10L)
        return thread
    }

    private fun message(thread: ChatThread?, user: UserAccount?): ChatMessage {
        val message = ChatMessage(thread, user, ChatMessageRole.USER, "", null)
        ReflectionTestUtils.setField(message, "id", 20L)
        ReflectionTestUtils.setField(message, "createdAt", Instant.parse("2026-06-13T00:00:00Z"))
        return message
    }

    private fun attachment(message: ChatMessage?): ChatAttachment {
        val attachment = ChatAttachment(
            message,
            ChatAttachmentType.IMAGE,
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "chart.png",
            "image/jpeg",
            100L,
            100,
            100,
            "sha256",
            null
        )
        ReflectionTestUtils.setField(attachment, "id", 30L)
        return attachment
    }

    private fun storedAttachment(): StoredChatAttachment {
        return StoredChatAttachment(
            "IMAGE",
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "chart.png",
            "image/jpeg",
            100L,
            100,
            100,
            "sha256",
            java.util.Map.of<String, Any?>(),
            mutableListOf<String>(
                "chat-attachments/test/display.jpg",
                "chat-attachments/test/preview.jpg",
                "analysis-images/test/analysis.jpg"
            ),
            StoredImageVariant(
                "LOCAL",
                "analysis-images/test/analysis.jpg",
                "analysis.jpg",
                "image/jpeg",
                120L,
                200,
                200,
                "analysis-sha256"
            )
        )
    }
}
