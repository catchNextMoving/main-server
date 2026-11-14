package wcwdfu.weasel.chat.service

import jakarta.persistence.EntityManager
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.infra.ChatThreadRepository
import wcwdfu.weasel.search.config.ChartSearchExecutionIdentity
import wcwdfu.weasel.search.domain.*
import wcwdfu.weasel.search.service.ChartSearchJobService
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository

@Tag("medium")
@SpringBootTest
class ChatConcurrencyIntegrationTest @Autowired constructor(
    private val chatService: ChatService,
    private val jobService: ChartSearchJobService,
    private val executionIdentity: ChartSearchExecutionIdentity,
    private val entityManager: EntityManager,
    private val threadRepository: ChatThreadRepository,
    private val userRepository: UserAccountRepository,
    private val jdbc: JdbcTemplate,
    private val dataSource: DataSource,
    transactionManager: PlatformTransactionManager
) {
    private val transaction = TransactionTemplate(transactionManager)

    @Test
    fun concurrentMessagesPreserveStoredMessageCount() {
        withUser { user ->
            val thread = chatService.createThread(user.googleSub, "Concurrent messages", "initial", null, null)!!
            val results = concurrentAfterRowLock("chat_thread", thread.id!!) {
                chatService.createUserMessage(user.googleSub, thread.id, "concurrent", null, null)
            }
            assertThat(results).containsExactly("OK", "OK")
            assertThat(jdbc.queryForObject("select count(*) from chat_message where thread_id = ?", Long::class.java, thread.id)).isEqualTo(3L)
            assertThat(jdbc.queryForObject("select message_count from chat_thread where id = ?", Long::class.java, thread.id)).isEqualTo(3L)
        }
    }

    @Test
    fun concurrentMessagesCannotExceedTheProcessLimit() {
        withUser { user ->
            val thread = chatService.createThread(user.googleSub, "Process limit", "initial", null, null)!!
            jdbc.update("""insert into chat_message(thread_id, user_id, role, content, created_at)
                select ?, ?, 'USER', 'existing', now() from generate_series(1, 38)""", thread.id, user.id)
            jdbc.update("update chat_thread set message_count = 39 where id = ?", thread.id)
            val results = concurrentAfterRowLock("chat_thread", thread.id!!) {
                chatService.createUserMessage(user.googleSub, thread.id, "last permitted", null, null)
            }
            assertThat(results).containsExactlyInAnyOrder("OK", "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED")
            assertThat(jdbc.queryForObject("select count(*) from chat_message where thread_id = ?", Long::class.java, thread.id)).isEqualTo(40L)
            assertThat(jdbc.queryForObject("select message_count from chat_thread where id = ?", Long::class.java, thread.id)).isEqualTo(40L)
        }
    }

    @Test
    fun concurrentCreationCannotExceedTheThreadLimit() {
        withUser { user ->
            repeat(39) { threadRepository.saveAndFlush(ChatThread(user, "Existing thread")) }
            val results = concurrentAfterRowLock("user_account", user.id!!) {
                chatService.createThread(user.googleSub, "Last permitted", "initial", null, null)
            }
            assertThat(results).containsExactlyInAnyOrder("OK", "CHAT_THREAD_LIMIT_EXCEEDED")
            assertThat(jdbc.queryForObject("select count(*) from chat_thread where user_id = ?", Long::class.java, user.id)).isEqualTo(40L)
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun lateSearchProgressDoesNotReplaceANewerUserMessagePreview(sameTimestamp: Boolean) {
        withUser { user ->
            val (threadId, requestId) = pendingSearch(user)
            chatService.createUserMessage(user.googleSub, threadId, "newer user message", null, null)
            if (sameTimestamp) alignLatestMessageTimestamp(threadId)
            val before = chatService.thread(user.googleSub, threadId)!!
            assertThat(jobService.start(requestId)).isTrue()
            val after = chatService.thread(user.googleSub, threadId)!!
            assertThat(after.lastMessagePreview).isEqualTo("newer user message")
            assertThat(after.lastMessageAt).isEqualTo(before.lastMessageAt)
            assertThat(after.messageCount).isEqualTo(3L)
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun concurrentSearchProgressAndAppendPreserveTheLatestMessageAndCount(sameTimestamp: Boolean) {
        withUser { user ->
            val (threadId, requestId) = pendingSearch(user)
            val invocation = AtomicInteger()
            val results = concurrentAfterRowLock("chat_thread", threadId) {
                if (invocation.getAndIncrement() == 0) jobService.start(requestId)
                else {
                    chatService.createUserMessage(user.googleSub, threadId, "newer user message", null, null)
                    if (sameTimestamp) alignLatestMessageTimestamp(threadId)
                }
            }
            assertThat(results).containsExactly("OK", "OK")
            val thread = chatService.thread(user.googleSub, threadId)!!
            assertThat(thread.messageCount).isEqualTo(3L)
            assertThat(thread.lastMessagePreview).isEqualTo("newer user message")
            assertThat(thread.status).isEqualTo("ACTIVE")
        }
    }

    @Test
    fun deletionAndSearchProgressUseAConsistentLockOrder() {
        withUser { user ->
            val (threadId, requestId) = pendingSearch(user)
            val invocation = AtomicInteger()
            val results = concurrentAfterRowLock("chart_search_request", requestId) {
                if (invocation.getAndIncrement() == 0) jobService.start(requestId)
                else chatService.deleteThread(user.googleSub, threadId)
            }
            assertThat(results).containsExactly("OK", "OK")
            assertThat(jdbc.queryForObject("select status from chat_thread where id = ?", String::class.java, threadId)).isEqualTo("DELETED")
            assertThat(jdbc.queryForObject("select status from chart_search_request where id = ?", String::class.java, requestId)).isEqualTo("CANCELLED")
        }
    }

    private fun alignLatestMessageTimestamp(threadId: Long) {
        jdbc.update("""update chat_message set created_at = (select created_at from chat_message where thread_id = ? and role = 'ASSISTANT')
            where thread_id = ? and content = 'newer user message'""", threadId, threadId)
        jdbc.update("""update chat_thread set last_message_at = (select created_at from chat_message where thread_id = ? and role = 'ASSISTANT')
            where id = ?""", threadId, threadId)
    }

    private fun pendingSearch(user: UserAccount): Pair<Long, Long> {
        return transaction.execute {
            val thread = ChatThread(user, "Search race")
            entityManager.persist(thread)
            val message = ChatMessage(thread, user, ChatMessageRole.USER, "chart", null)
            entityManager.persist(message)
            val attachment = ChatAttachment(
                message, ChatAttachmentType.IMAGE, "LOCAL", "qa/race-nonexistent.jpg", "chart.jpg",
                "image/jpeg", 10L, 1, 1, null, null
            )
            entityManager.persist(attachment)
            val assistant = ChatMessage(thread, null, ChatMessageRole.ASSISTANT, "queued", null)
            entityManager.persist(assistant)
            thread.recordMessage("chart", message.createdAt)
            thread.recordMessage("queued", assistant.createdAt)
            val request = ChartSearchRequest(
                user, AccountTier.FREE, thread, message, attachment, ChartSearchMode.IMAGE_ONLY, null,
                ChartSearchAssetScope.ANY_ASSET_CLASS, ChartSearchInstrumentTypeScope.ANY,
                ChartSearchTimeframeMode.ANY_TIMEFRAME, null, ChartSearchSymbolMode.ANY_SYMBOL,
                null, null, 20, 0, null
            )
            request.attachAssistantMessage(assistant)
            request.reserveExecution(executionIdentity.ownerId(), Instant.now().plusSeconds(120))
            entityManager.persist(request)
            entityManager.flush()
            thread.id!! to request.id!!
        }
    }

    private fun concurrentAfterRowLock(table: String, id: Long, action: () -> Any?): List<String> {
        val backendIds = LinkedBlockingQueue<Int>()
        Executors.newFixedThreadPool(2).use { executor ->
            dataSource.connection.use { blocker ->
                blocker.autoCommit = false
                blocker.prepareStatement("select id from $table where id = ? for update").use { statement ->
                    statement.setLong(1, id)
                    statement.executeQuery().use { assertThat(it.next()).isTrue() }
                }
                val futures = (1..2).map {
                    executor.submit(Callable {
                        try {
                            transaction.execute {
                                backendIds.put(jdbc.queryForObject("select pg_backend_pid()", Int::class.java)!!)
                                action()
                                "OK"
                            }
                        } catch (exception: ChatApiException) { requireNotNull(exception.code) }
                    })
                }
                try {
                    val first = backendIds.poll(10, TimeUnit.SECONDS)
                    val second = backendIds.poll(10, TimeUnit.SECONDS)
                    assertThat(first).isNotNull()
                    assertThat(second).isNotNull()
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                    var blocked = 0
                    while (System.nanoTime() < deadline) {
                        blocked = jdbc.queryForObject(
                            "select count(*) from pg_stat_activity where pid in (?, ?) and wait_event_type = 'Lock'",
                            Int::class.java, first, second
                        )!!
                        if (blocked == 2) break
                        Thread.sleep(20)
                    }
                    assertThat(blocked).describedAs("Both requests must contend before the blocker is released").isEqualTo(2)
                } finally { blocker.rollback() }
                return futures.map { it.get(20, TimeUnit.SECONDS) }
            }
        }
    }

    private fun withUser(action: (UserAccount) -> Unit) {
        val suffix = UUID.randomUUID().toString()
        val user = userRepository.saveAndFlush(UserAccount(
            "chat-race-$suffix", "chat-race-$suffix@example.com", true,
            "race-${suffix.take(10)}", "Chat race", null, Instant.now()
        ))
        try { action(user) } finally {
            jdbc.update("delete from chart_search_request where user_id = ?", user.id)
            jdbc.update("delete from chat_attachment where message_id in (select id from chat_message where thread_id in (select id from chat_thread where user_id = ?))", user.id)
            jdbc.update("delete from chat_message where thread_id in (select id from chat_thread where user_id = ?)", user.id)
            jdbc.update("delete from chat_thread where user_id = ?", user.id)
            userRepository.deleteById(user.id!!)
        }
    }
}
