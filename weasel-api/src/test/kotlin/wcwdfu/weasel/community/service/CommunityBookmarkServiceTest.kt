package wcwdfu.weasel.community.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.community.api.response.CommunityPostResponse
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostBookmark
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.util.*

class CommunityBookmarkServiceTest {
    private val postRepository: CommunityPostRepository =
        Mockito.mock<CommunityPostRepository>(CommunityPostRepository::class.java)
    private val bookmarkRepository: CommunityPostBookmarkRepository = Mockito.mock<CommunityPostBookmarkRepository>(
        CommunityPostBookmarkRepository::class.java
    )
    private val actorResolver: CommunityActorResolver =
        Mockito.mock<CommunityActorResolver>(CommunityActorResolver::class.java)
    private val responseMapper: CommunityResponseMapper =
        Mockito.mock<CommunityResponseMapper>(CommunityResponseMapper::class.java)
    private val service = CommunityBookmarkService(
        postRepository, bookmarkRepository, actorResolver, responseMapper
    )

    @Test
    fun bookmarkIsIdempotentAndReturnsBookmarkedPost() {
        val actor = CommunityActor(user(1L))
        val post = post(actor.user, 10L)
        val expected: CommunityPostResponse? = Mockito.mock<CommunityPostResponse>(CommunityPostResponse::class.java)
        org.mockito.kotlin.whenever(actorResolver.require(null)).thenReturn(actor)
        org.mockito.kotlin.whenever(postRepository.findByIdAndDeletedAtIsNull(10L))
            .thenReturn(Optional.of<CommunityPost>(post))
        org.mockito.kotlin.whenever(responseMapper.post(post, actor)).thenReturn(expected)

        val response = service.bookmark(null, 10L)

        Assertions.assertThat<CommunityPostResponse?>(response).isSameAs(expected)
        Mockito.verify<CommunityPostBookmarkRepository>(bookmarkRepository).insertIgnore(10L, 1L)
    }

    @Test
    fun existingBookmarkIsNotInsertedAgain() {
        val actor = CommunityActor(user(1L))
        val post = post(actor.user, 10L)
        val existing = CommunityPostBookmark(post, actor.user)
        org.mockito.kotlin.whenever(actorResolver.require(null)).thenReturn(actor)
        org.mockito.kotlin.whenever(postRepository.findByIdAndDeletedAtIsNull(10L))
            .thenReturn(Optional.of<CommunityPost>(post))

        service.bookmark(null, 10L)

        Mockito.verify<CommunityPostBookmarkRepository>(bookmarkRepository).insertIgnore(10L, 1L)
    }

    @Test
    fun deleteBookmarkIsIdempotent() {
        val actor = CommunityActor(user(1L))
        val post = post(actor.user, 10L)
        val existing = CommunityPostBookmark(post, actor.user)
        org.mockito.kotlin.whenever(actorResolver.require(null)).thenReturn(actor)
        org.mockito.kotlin.whenever(bookmarkRepository.findByPostIdAndUserId(10L, 1L)).thenReturn(
            Optional.of<CommunityPostBookmark>(existing)
        )

        service.deleteBookmark(null, 10L)

        Mockito.verify<CommunityPostBookmarkRepository>(bookmarkRepository).delete(existing)
    }

    private fun user(id: Long?): UserAccount {
        val user = UserAccount(
            "sub-" + id, id.toString() + "@example.com", true, "user-" + id, "User", null, Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", id)
        return user
    }

    private fun post(author: UserAccount?, id: Long?): CommunityPost {
        val post = CommunityPost(
            CommunityCategory.FREE, author, "title", null, "content", 1
        )
        ReflectionTestUtils.setField(post, "id", id)
        return post
    }
}
