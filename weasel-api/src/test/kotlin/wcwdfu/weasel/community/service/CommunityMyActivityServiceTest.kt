package wcwdfu.weasel.community.service

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.community.api.response.CommunityCommentResponse
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityReactionType
import wcwdfu.weasel.community.infra.CommunityCommentRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

class CommunityMyActivityServiceTest {
    private val postRepository: CommunityPostRepository =
        Mockito.mock<CommunityPostRepository>(CommunityPostRepository::class.java)
    private val commentRepository: CommunityCommentRepository = Mockito.mock<CommunityCommentRepository>(
        CommunityCommentRepository::class.java
    )
    private val actorResolver: CommunityActorResolver =
        Mockito.mock<CommunityActorResolver>(CommunityActorResolver::class.java)
    private val responseMapper: CommunityResponseMapper =
        Mockito.mock<CommunityResponseMapper>(CommunityResponseMapper::class.java)
    private val service = CommunityMyActivityService(
        postRepository, commentRepository, actorResolver, responseMapper
    )
    private var actor: CommunityActor? = null

    @BeforeEach
    fun setUp() {
        actor = CommunityActor(user(1L))
        org.mockito.kotlin.whenever(actorResolver.require(null)).thenReturn(actor)
    }

    @Test
    fun myPostsUseOneBasedPageAndCapPageSizeAtFifty() {
        val projection: CommunityPostSummaryProjection = Mockito.mock<CommunityPostSummaryProjection>(
            CommunityPostSummaryProjection::class.java
        )
        val summary: CommunityPostSummaryResponse =
            Mockito.mock<CommunityPostSummaryResponse>(CommunityPostSummaryResponse::class.java)
        org.mockito.kotlin.whenever(
            postRepository.findAuthoredSummaries(
                org.mockito.kotlin.anyOrNull<Long>(),
                org.mockito.kotlin.anyOrNull<Pageable>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            val pageable = invocation.getArgument<Pageable?>(1)
            PageImpl<CommunityPostSummaryProjection>(java.util.List.of<CommunityPostSummaryProjection>(projection), pageable, 1)
        })
        org.mockito.kotlin.whenever(
            responseMapper.summaries(
                java.util.List.of<CommunityPostSummaryProjection>(
                    projection
                ), actor
            )
        ).thenReturn(
            java.util.List.of<CommunityPostSummaryResponse>(summary)
        )

        val response = service.authoredPosts(null, 2, 100)

        val pageable = org.mockito.kotlin.argumentCaptor<Pageable>()
        Mockito.verify<CommunityPostRepository>(postRepository)
            .findAuthoredSummaries(org.mockito.kotlin.eq(1L), pageable.capture())
        Assertions.assertThat(pageable.lastValue.pageNumber).isEqualTo(1)
        Assertions.assertThat(pageable.lastValue.pageSize).isEqualTo(50)
        Assertions.assertThat(response.page).isEqualTo(2)
        Assertions.assertThat(response.pageSize).isEqualTo(50)
    }

    @Test
    fun likedCommentsQueryOnlyLikeReactions() {
        val pageable = PageRequest.of(0, 20)
        org.mockito.kotlin.whenever(
            commentRepository.findReactedComments(
                1L,
                CommunityReactionType.LIKE,
                pageable
            )
        )
            .thenReturn(PageImpl<CommunityComment>(mutableListOf<CommunityComment>(), pageable, 0))

        val response = service.likedComments(null, 1, 20)

        Mockito.verify<CommunityCommentRepository>(commentRepository)
            .findReactedComments(1L, CommunityReactionType.LIKE, pageable)
        Assertions.assertThat<CommunityCommentResponse?>(response.items).isEmpty()
    }

    @Test
    fun myActivityUsesTenItemsAsDefaultPageSize() {
        val pageable = PageRequest.of(0, 10)
        org.mockito.kotlin.whenever(postRepository.findBookmarkedSummaries(1L, pageable))
            .thenReturn(
                PageImpl<CommunityPostSummaryProjection>(
                    mutableListOf<CommunityPostSummaryProjection>(),
                    pageable,
                    0
                )
            )

        val response = service.bookmarkedPosts(null, null, null)

        Mockito.verify<CommunityPostRepository>(postRepository).findBookmarkedSummaries(1L, pageable)
        Assertions.assertThat(response.page).isEqualTo(1)
        Assertions.assertThat(response.pageSize).isEqualTo(10)
    }

    private fun user(id: Long?): UserAccount {
        val user = UserAccount(
            "sub-" + id, id.toString() + "@example.com", true, "user-" + id, "User", null, Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", id)
        return user
    }
}
