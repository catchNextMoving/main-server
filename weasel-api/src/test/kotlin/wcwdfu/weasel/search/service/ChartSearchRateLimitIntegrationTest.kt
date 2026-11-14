package wcwdfu.weasel.search.service

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.data.domain.PageRequest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.chat.service.ChatService
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage
import wcwdfu.weasel.chat.storage.ImageStorageOptions
import wcwdfu.weasel.chat.storage.StoredChatAttachment
import wcwdfu.weasel.search.infra.ChartSearchRequestRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.*
import java.util.concurrent.*
import java.util.function.Consumer
import java.util.function.Supplier

@Tag("medium")
@SpringBootTest
class ChartSearchRateLimitIntegrationTest {
    @Autowired
    private lateinit var chatService: ChatService

    @Autowired
    private lateinit var searchRepository: ChartSearchRequestRepository

    @Autowired
    private lateinit var userRepository: UserAccountRepository

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionTemplate: TransactionTemplate

    @MockitoBean
    private lateinit var jobLauncher: ChartSearchJobLauncher

    @MockitoBean
    private lateinit var streamService: ChartSearchStreamService

    @MockitoBean
    private lateinit var recoveryService: ChartSearchRecoveryService

    @MockitoBean
    private lateinit var attachmentStorage: ChatAttachmentStorage

    @MockitoBean
    private lateinit var clock: Clock

    @BeforeEach
    fun setUp() {
        org.mockito.kotlin.whenever(clock.instant()).thenReturn(NOW)
        org.mockito.kotlin.whenever(
            attachmentStorage.storeImage(
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<MultipartFile>(),
                org.mockito.kotlin.anyOrNull<ImageStorageOptions>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val key = "test/" + UUID.randomUUID() + ".jpg"
            StoredChatAttachment(
                "IMAGE", "LOCAL", key, "chart.jpg", "image/jpeg", 1L,
                1, 1, "test-sha", null, java.util.List.of<String>(key), null
            )
        })
    }

    @Test
    fun acceptsTwentyThenRejectsBothEntryPointsWithoutSavingOrLaunching() {
        val user = user()
        val threadId = history(user, 19)
        val twentiethThread = start(user)
        finish(user, "FAILED")
        Mockito.clearInvocations<ChartSearchJobLauncher?>(jobLauncher)
        val threadsBefore = count("chat_thread")
        val messagesBefore = count("chat_message")
        val attachmentsBefore = count("chat_attachment")

        assertRateLimited(Runnable { start(user) })
        assertRateLimited(Runnable {
            chatService.createUserMessage(
                user.googleSub, threadId, "", null, java.util.List.of<MultipartFile>(image())
            )
        })

        Assertions.assertThat(countSearches(user)).isEqualTo(20)
        Assertions.assertThat(count("chat_thread")).isEqualTo(threadsBefore)
        Assertions.assertThat(count("chat_message")).isEqualTo(messagesBefore)
        Assertions.assertThat(count("chat_attachment")).isEqualTo(attachmentsBefore)
        Mockito.verify<ChartSearchJobLauncher>(jobLauncher, Mockito.never()).launch(org.mockito.kotlin.anyOrNull<Long>())

        chatService.createUserMessage(
            user.googleSub,
            twentiethThread,
            "text only",
            null,
            mutableListOf<MultipartFile>()
        )
        chatService.messages(user.googleSub, twentiethThread, null, 20)
        Assertions.assertThat(countSearches(user)).isEqualTo(20)
    }

    @Test
    fun releasesASlotAtExactlySixtyMinutesAndKeepsAccountsIndependent() {
        val user = user()
        history(user, 20)
        assertRateLimited(Runnable { start(user) })
        val oldestId = jdbc.queryForObject<Long>(
            "select min(id) from chart_search_request where user_id = ?", Long::class.java, user.id
        )
        jdbc.update(
            "update chart_search_request set created_at = ? where id = ?",
            Timestamp.from(NOW.minusSeconds(3600)), oldestId
        )

        start(user)
        Assertions.assertThat(countSearches(user)).isEqualTo(21)
        start(user())
    }

    @Test
    fun deletedThreadsAndAllTerminalStatusesStillConsumeQuota() {
        val user = user()
        val lastThread = history(user, 20)
        jdbc.update(
            """update chart_search_request
set status = case mod(id, 4)
    when 0 then 'FAILED' when 1 then 'CANCELLED'
    when 2 then 'NEEDS_INPUT' else 'SUCCEEDED' end
where user_id = ?""", user.id
        )
        chatService.deleteThread(user.googleSub, lastThread)

        assertRateLimited(Runnable { start(user) })
        Assertions.assertThat(countSearches(user)).isEqualTo(20)
    }

    @Test
    fun adminsExceedTwentyButStillKeepTheConcurrencyLimit() {
        val admin = user()
        jdbc.update("update user_account set role = 'ADMIN' where id = ?", admin.id)
        history(admin, 21)
        start(admin)
        start(admin)

        Assertions.assertThatThrownBy(ThrowingCallable { start(admin) }).isInstanceOfSatisfying<ChatApiException?>(
            ChatApiException::class.java,
            Consumer { exception: ChatApiException ->
                Assertions.assertThat(exception.code).isEqualTo("ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED")
            })
        Assertions.assertThat(countSearches(admin)).isEqualTo(23)
    }

    @Test
    fun rollingBackAnAcceptedSearchDoesNotConsumeQuotaOrLaunchWork() {
        val user = user()
        history(user, 19)
        Mockito.clearInvocations<ChartSearchJobLauncher?>(jobLauncher)

        transactionTemplate.executeWithoutResult(Consumer { status: TransactionStatus ->
            start(user)
            status.setRollbackOnly()
        })

        Assertions.assertThat(countSearches(user)).isEqualTo(19)
        Mockito.verify<ChartSearchJobLauncher>(jobLauncher, Mockito.never()).launch(org.mockito.kotlin.anyOrNull<Long>())
        start(user)
        Assertions.assertThat(countSearches(user)).isEqualTo(20)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun simultaneousRequestsForTheLastSlotAcceptExactlyOne() {
        val user = user()
        history(user, 19)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val first: Future<String?> = executor.submit<String?>(Callable { concurrentStart(user, ready, start) })
            val second: Future<String?> = executor.submit<String?>(Callable { concurrentStart(user, ready, start) })
            Assertions.assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            Assertions.assertThat<String?>(
                java.util.List.of<String>(
                    first.get(20, TimeUnit.SECONDS),
                    second.get(20, TimeUnit.SECONDS)
                )
            )
                .containsExactlyInAnyOrder("ACCEPTED", "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED")
        }
        Assertions.assertThat(countSearches(user)).isEqualTo(20)
    }

    @Test
    fun recentStartsQueryIsBoundedAndOrderedNewestFirst() {
        val user = user()
        history(user, 3)
        val ids: MutableList<Long> = jdbc.queryForList<Long>(
            "select id from chart_search_request where user_id = ? order by id", Long::class.java, user.id
        ).map { requireNotNull(it) }.toMutableList()
        for (index in ids.indices) {
            jdbc.update(
                "update chart_search_request set created_at = ? where id = ?",
                Timestamp.from(NOW.minusSeconds((30 - index * 10).toLong())), ids.get(index)
            )
        }

        Assertions.assertThat<Instant?>(
            searchRepository.findRecentCreatedAtByUserId(
                user.id, NOW.minusSeconds(3600), PageRequest.of(0, 2)
            )
        ).containsExactly(NOW.minusSeconds(10), NOW.minusSeconds(20))
    }

    @kotlin.Throws(Exception::class)
    private fun concurrentStart(user: UserAccount, ready: CountDownLatch, start: CountDownLatch): String? {
        ready.countDown()
        check(start.await(10, TimeUnit.SECONDS)) { "Concurrent start timed out." }
        try {
            start(user)
            return "ACCEPTED"
        } catch (exception: ChatApiException) {
            return exception.code
        }
    }

    private fun history(user: UserAccount, count: Int): Long {
        var lastThread: Long = 0
        for (index in 0..<count) {
            lastThread = start(user)
            finish(user, "FAILED")
        }
        jdbc.update(
            "update chart_search_request set created_at = ? where user_id = ?",
            Timestamp.from(NOW.minusSeconds(30)), user.id
        )
        return lastThread
    }

    private fun finish(user: UserAccount, status: String?) {
        jdbc.update("update chart_search_request set status = ? where user_id = ?", status, user.id)
    }

    private fun start(user: UserAccount): Long {
        return chatService.createThread(
            user.googleSub,
            "Rate limit test",
            "",
            null,
            java.util.List.of<MultipartFile>(image())
        )!!.id!!
    }

    private fun image(): MockMultipartFile {
        return MockMultipartFile("images", "chart.jpg", "image/jpeg", byteArrayOf(1))
    }

    private fun user(): UserAccount {
        val suffix = UUID.randomUUID().toString()
        return userRepository.saveAndFlush<UserAccount>(
            wcwdfu.weasel.user.account.domain.UserAccount(
                "search-limit-" + suffix,
                suffix + "@example.com",
                true,
                "limit-" + suffix.substring(0, 8),
                "Search Limit Test",
                null,
                ChartSearchRateLimitIntegrationTest.Companion.NOW
            )
        )
    }

    private fun countSearches(user: UserAccount): Long {
        return jdbc.queryForObject<Long>(
            "select count(*) from chart_search_request where user_id = ?", Long::class.java, user.id
        )!!
    }

    private fun count(table: String?): Long {
        return jdbc.queryForObject<Long>("select count(*) from " + table, Long::class.java)!!
    }

    private fun assertRateLimited(action: Runnable) {
        Assertions.assertThatThrownBy(ThrowingCallable { action.run() }).isInstanceOfSatisfying<ChatApiException?>(
            ChatApiException::class.java,
            Consumer { exception: ChatApiException ->
                Assertions.assertThat(exception.status.value()).isEqualTo(429)
                Assertions.assertThat(exception.code).isEqualTo("ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED")
                Assertions.assertThat<String?, Any?>(exception.details).containsEntry("maxRequests", 20)
            })
    }

    companion object {
        private val SCHEMA = "search_limit_it_" + UUID.randomUUID().toString().replace("-", "")
        private val NOW: Instant = Instant.now().truncatedTo(ChronoUnit.SECONDS)

        @DynamicPropertySource
        @JvmStatic
        fun isolatedSchema(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", Supplier {
                val url = System.getenv("TEST_DB_URL")
                url + (if (url.contains("?")) "&" else "?") + "currentSchema=" + SCHEMA + ",public"
            })
            registry.add("spring.flyway.schemas", Supplier { SCHEMA })
            registry.add("spring.flyway.default-schema", Supplier { SCHEMA })
            registry.add("spring.jpa.properties.hibernate.default_schema", Supplier { SCHEMA })
        }

        @AfterAll
        @JvmStatic
        fun cleanIsolatedSchema() {
            Assertions.assertThat(SCHEMA).matches("search_limit_it_[a-f0-9]{32}")
            Flyway.configure().dataSource(
                System.getenv("TEST_DB_URL"), System.getenv("TEST_DB_USERNAME"), System.getenv("TEST_DB_PASSWORD")
            ).schemas(SCHEMA).defaultSchema(SCHEMA).cleanDisabled(false).load().clean()
        }
    }
}
