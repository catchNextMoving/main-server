package wcwdfu.weasel.chat.service

import java.time.Instant
import java.util.UUID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.infra.ChatThreadRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.infra.UserAccountRepository

@Tag("medium")
@SpringBootTest
@Transactional
class ChatThreadPaginationIntegrationTest @Autowired constructor(
    private val chatService: ChatService,
    private val threadRepository: ChatThreadRepository,
    private val userRepository: UserAccountRepository
) {
    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3])
    fun secondPrecisionCursorVisitsEveryVisibleThreadExactlyOnce(pageSize: Int) {
        val owner = user()
        val otherUser = user()
        val sameSecondOlderId = thread(owner, "2026-11-14T10:00:00.900001Z")
        val sameSecondNewerId = thread(owner, "2026-11-14T10:00:00.100001Z")
        val previousSecond = thread(owner, "2026-11-14T09:59:59.999999Z")
        val nextSecond = thread(owner, "2026-11-14T10:00:01.000001Z")
        thread(otherUser, "2026-11-14T10:00:02Z")
        thread(owner, "2026-11-14T10:00:03Z").delete()
        threadRepository.flush()
        val expected = listOf(nextSecond.id, sameSecondNewerId.id, sameSecondOlderId.id, previousSecond.id)
        val visited = mutableListOf<Long?>()
        var beforeTime: Long? = null
        var beforeId: Long? = null
        do {
            val page = chatService.threads(owner.googleSub, beforeTime, beforeId, pageSize)
            val threads = page.threads!!
            assertThat(threads.size).isBetween(1, pageSize)
            visited.addAll(threads.map { it.id })
            assertThat(visited.size).isLessThanOrEqualTo(expected.size)
            beforeTime = page.nextBeforeLastMessageAt
            beforeId = page.nextBeforeThreadId
            if (beforeId != null) assertThat(beforeTime).isEqualTo(threads.last().lastMessageAt)
        } while (beforeId != null)
        assertThat(beforeTime).isNull()
        assertThat(visited).containsExactlyElementsOf(expected)
    }

    private fun user(): UserAccount {
        val suffix = UUID.randomUUID().toString()
        return userRepository.saveAndFlush(UserAccount(
            "chat-page-$suffix", "chat-page-$suffix@example.com", true,
            "cp-${suffix.take(10)}", "Chat paging", null, Instant.now()
        ))
    }

    private fun thread(owner: UserAccount, time: String): ChatThread {
        val thread = ChatThread(owner, "Paging fixture")
        thread.recordMessage("message", Instant.parse(time))
        return threadRepository.saveAndFlush(thread)
    }
}
