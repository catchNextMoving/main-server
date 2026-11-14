package wcwdfu.weasel.community.service

import java.util.Optional
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostReaction
import wcwdfu.weasel.community.domain.CommunityReactionType
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository
import wcwdfu.weasel.community.infra.CommunityCommentRepository
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatcher
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.test.util.ReflectionTestUtils
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.api.request.CommunityNoticeContentRequest
import wcwdfu.weasel.community.api.request.CreateCommunityCommentRequest
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest
import wcwdfu.weasel.community.api.response.CommunityCommentResponse
import wcwdfu.weasel.community.api.response.CommunityPostResponse
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse
import wcwdfu.weasel.community.domain.*
import wcwdfu.weasel.community.infra.*
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import java.time.Instant
import java.util.*

class CommunityServiceTest {
    private val postRepository: CommunityPostRepository =
        Mockito.mock<CommunityPostRepository>(CommunityPostRepository::class.java)
    private val noticeContentRepository: CommunityNoticeContentRepository? =
        Mockito.mock<CommunityNoticeContentRepository>(CommunityNoticeContentRepository::class.java)
    private val commentRepository: CommunityCommentRepository =
        Mockito.mock<CommunityCommentRepository>(CommunityCommentRepository::class.java)
    private val postReactionRepository: CommunityPostReactionRepository =
        Mockito.mock<CommunityPostReactionRepository>(CommunityPostReactionRepository::class.java)
    private val commentReactionRepository: CommunityCommentReactionRepository? =
        Mockito.mock<CommunityCommentReactionRepository>(CommunityCommentReactionRepository::class.java)
    private val actorResolver: CommunityActorResolver =
        Mockito.mock<CommunityActorResolver>(CommunityActorResolver::class.java)
    private val responseMapper: CommunityResponseMapper =
        Mockito.mock<CommunityResponseMapper>(CommunityResponseMapper::class.java)
    private val viewService: CommunityPostViewService? =
        Mockito.mock<CommunityPostViewService>(CommunityPostViewService::class.java)
    private val attachmentService: CommunityAttachmentService? =
        Mockito.mock<CommunityAttachmentService>(CommunityAttachmentService::class.java)
    private val auditService: CommunityAuditService? =
        Mockito.mock<CommunityAuditService>(CommunityAuditService::class.java)
    private val bookmarkService: CommunityBookmarkService? =
        Mockito.mock<CommunityBookmarkService>(CommunityBookmarkService::class.java)
    private val myActivityService: CommunityMyActivityService? =
        Mockito.mock<CommunityMyActivityService>(CommunityMyActivityService::class.java)
    private var service: CommunityService? = null
    private var actor: CommunityActor? = null
    private val objectMapper = ObjectMapper()

    @BeforeEach
    fun setUp() {
        actor = CommunityActor(user(1L))
        org.mockito.kotlin.whenever(actorResolver.require(org.mockito.kotlin.anyOrNull<OAuth2User>())).thenReturn(actor)
        val authorizationPolicy = CommunityAuthorizationPolicy()
        val contentValidator = CommunityContentValidator()
        val postContentService = CommunityPostContentService(
            CommunityRichTextValidator(objectMapper),
            noticeContentRepository!!
        )
        val postService = CommunityPostService(
            postRepository,
            actorResolver,
            authorizationPolicy,
            contentValidator,
            postContentService,
            responseMapper,
            viewService!!,
            attachmentService!!,
            auditService!!
        )
        val commentService = CommunityCommentService(
            postRepository,
            commentRepository,
            actorResolver,
            authorizationPolicy,
            contentValidator,
            responseMapper,
            auditService
        )
        val reactionService = CommunityReactionService(
            postRepository,
            commentRepository,
            postReactionRepository,
            commentReactionRepository!!,
            actorResolver,
            contentValidator,
            responseMapper
        )
        service = CommunityService(
            postService,
            commentService,
            reactionService,
            bookmarkService!!,
            myActivityService!!
        )
    }

    @Test
    fun replyToReplyIsFlattenedUnderRootComment() {
        val post = post(10L)
        val root = comment(100L, post, null, 0.toShort())
        val reply = comment(101L, post, root, 1.toShort())
        val expected: CommunityCommentResponse? =
            Mockito.mock<CommunityCommentResponse>(CommunityCommentResponse::class.java)
        org.mockito.kotlin.whenever(postRepository.findActiveByIdForUpdate(10L))
            .thenReturn(Optional.of<CommunityPost>(post))
        org.mockito.kotlin.whenever(commentRepository.findByIdForUpdate(101L))
            .thenReturn(Optional.of<CommunityComment>(reply))
        org.mockito.kotlin.whenever(commentRepository.save<CommunityComment>(org.mockito.kotlin.anyOrNull<CommunityComment>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val saved = invocation.getArgument<CommunityComment?>(0)
                ReflectionTestUtils.setField(saved, "id", 102L)
                saved
            })
        org.mockito.kotlin.whenever(
            responseMapper.comment(
                org.mockito.kotlin.anyOrNull<CommunityComment>(),
                org.mockito.kotlin.anyOrNull<CommunityActor>()
            )
        ).thenReturn(expected)

        val actual = service!!.createComment(
            null, 10L, CreateCommunityCommentRequest(" reply ", 101L)
        )

        val captor = org.mockito.kotlin.argumentCaptor<CommunityComment>()
        Mockito.verify<CommunityCommentRepository>(commentRepository).save<CommunityComment>(captor.capture())
        Assertions.assertThat(captor.lastValue.depth).isEqualTo(1.toShort())
        Assertions.assertThat<CommunityComment?>(captor.lastValue.parentComment).isSameAs(root)
        Assertions.assertThat(captor.lastValue.content).isEqualTo("reply")
        Assertions.assertThat(post.commentCount).isEqualTo(1)
        Assertions.assertThat<CommunityCommentResponse?>(actual).isSameAs(expected)
    }

    @Test
    fun parentFromAnotherPostIsRejected() {
        val post = post(10L)
        val otherParent = comment(100L, post(11L), null, 0.toShort())
        org.mockito.kotlin.whenever(postRepository.findActiveByIdForUpdate(10L))
            .thenReturn(Optional.of<CommunityPost>(post))
        org.mockito.kotlin.whenever(commentRepository.findByIdForUpdate(100L))
            .thenReturn(Optional.of<CommunityComment>(otherParent))

        Assertions.assertThatThrownBy(ThrowingCallable {
            service!!.createComment(
                null, 10L, CreateCommunityCommentRequest("reply", 100L)
            )
        }).isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_COMMENT_PARENT_MISMATCH")
    }

    @Test
    fun pressingSamePostReactionAgainCancelsIt() {
        val post = post(10L)
        post.changeReactionCounts(null, CommunityReactionType.LIKE)
        val reaction = CommunityPostReaction(post, actor!!.user, CommunityReactionType.LIKE)
        val expected: CommunityPostResponse? = Mockito.mock<CommunityPostResponse>(CommunityPostResponse::class.java)
        org.mockito.kotlin.whenever(postRepository.findActiveByIdForUpdate(10L))
            .thenReturn(Optional.of<CommunityPost>(post))
        org.mockito.kotlin.whenever(
            postReactionRepository.findForUpdateByPostIdAndUserId(
                10L,
                1L
            )
        ).thenReturn(Optional.of<CommunityPostReaction>(reaction))
        org.mockito.kotlin.whenever(responseMapper.post(post, actor)).thenReturn(expected)

        val actual = service!!.reactToPost(null, 10L, "like")

        Mockito.verify<CommunityPostReactionRepository>(postReactionRepository).delete(reaction)
        Assertions.assertThat(post.likeCount).isZero()
        Assertions.assertThat<CommunityPostResponse?>(actual).isSameAs(expected)
    }

    @Test
    fun noticesRejectPostReaction() {
        val notice = CommunityPost.notice(user(2L))
        ReflectionTestUtils.setField(notice, "id", 10L)
        org.mockito.kotlin.whenever(postRepository.findActiveByIdForUpdate(10L))
            .thenReturn(Optional.of<CommunityPost>(notice))

        Assertions.assertThatThrownBy(ThrowingCallable { service!!.reactToPost(null, 10L, "like") })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_POST_REACTION_NOT_ALLOWED")
    }

    @Test
    fun noticePageSizeIsCappedAtTen() {
        org.mockito.kotlin.whenever(
            postRepository.findByCategoryAndDeletedAtIsNull<Any>(
                org.mockito.kotlin.anyOrNull<CommunityCategory>(),
                org.mockito.kotlin.anyOrNull<Pageable>(),
                org.mockito.kotlin.anyOrNull<Class<Any>>()
            )
        )
            .thenReturn(PageImpl<Any>(mutableListOf<Any>()))
        org.mockito.kotlin.whenever(
            responseMapper.summaries(
                org.mockito.kotlin.anyOrNull<MutableList<CommunityPostSummaryProjection>>(),
                org.mockito.kotlin.anyOrNull<CommunityActor>()
            )
        ).thenReturn(mutableListOf<CommunityPostSummaryResponse>())

        service!!.posts(null, "notices", 1, 100)

        val captor = org.mockito.kotlin.argumentCaptor<Pageable>()
        Mockito.verify<CommunityPostRepository>(postRepository).findByCategoryAndDeletedAtIsNull<Any>(
            org.mockito.kotlin.anyOrNull<CommunityCategory>(),
            captor.capture(),
            org.mockito.kotlin.anyOrNull<Class<Any>>()
        )
        Assertions.assertThat(captor.lastValue.pageSize).isEqualTo(10)
        Assertions.assertThat(captor.lastValue.sort.getOrderFor("pinned")!!.direction.isDescending())
            .isTrue()
        Assertions.assertThat(captor.lastValue.sort.getOrderFor("createdAt")!!.direction.isDescending())
            .isTrue()
        Assertions.assertThat(captor.lastValue.sort.getOrderFor("id")!!.direction.isDescending()).isTrue()
    }

    @Test
    fun authorCanLoadPostForEditWithoutRecordingAnotherView() {
        val ownPost = post(actor!!.user)
        ReflectionTestUtils.setField(ownPost, "id", 10L)
        val expected: CommunityPostResponse? = Mockito.mock<CommunityPostResponse>(CommunityPostResponse::class.java)
        org.mockito.kotlin.whenever(postRepository.findByIdAndDeletedAtIsNull(10L))
            .thenReturn(Optional.of<CommunityPost>(ownPost))
        org.mockito.kotlin.whenever(responseMapper.post(ownPost, actor)).thenReturn(expected)

        val actual = service!!.postForEdit(null, 10L)

        Assertions.assertThat<CommunityPostResponse?>(actual).isSameAs(expected)
        Mockito.verify<CommunityPostViewService>(viewService, Mockito.never())
            .recordView(org.mockito.kotlin.anyOrNull<Long>())
    }

    @Test
    fun anotherUserCannotLoadPostForEdit() {
        val anotherUsersPost = post(10L)
        org.mockito.kotlin.whenever(postRepository.findByIdAndDeletedAtIsNull(10L))
            .thenReturn(Optional.of<CommunityPost>(anotherUsersPost))

        Assertions.assertThatThrownBy(ThrowingCallable { service!!.postForEdit(null, 10L) })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_FORBIDDEN")
    }

    @Test
    fun adminCanLoadAnotherUsersPostForEdit() {
        ReflectionTestUtils.setField(requireNotNull(actor!!.user), "role", UserRole.ADMIN)
        val anotherUsersPost = post(10L)
        val expected: CommunityPostResponse? = Mockito.mock<CommunityPostResponse>(CommunityPostResponse::class.java)
        org.mockito.kotlin.whenever(postRepository.findByIdAndDeletedAtIsNull(10L))
            .thenReturn(Optional.of<CommunityPost>(anotherUsersPost))
        org.mockito.kotlin.whenever(responseMapper.post(anotherUsersPost, actor)).thenReturn(expected)

        Assertions.assertThat<CommunityPostResponse?>(service!!.postForEdit(null, 10L)).isSameAs(expected)
        Mockito.verify<CommunityPostViewService>(viewService, Mockito.never())
            .recordView(org.mockito.kotlin.anyOrNull<Long>())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun createsGeneralPostFromRichTextAndStoresServerExtractedText() {
        val expected: CommunityPostResponse? = Mockito.mock<CommunityPostResponse>(CommunityPostResponse::class.java)
        org.mockito.kotlin.whenever(postRepository.save<CommunityPost>(org.mockito.kotlin.anyOrNull<CommunityPost>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val saved = invocation.getArgument<CommunityPost?>(0)
                ReflectionTestUtils.setField(saved, "id", 10L)
                saved
            })
        org.mockito.kotlin.whenever(
            responseMapper.post(
                org.mockito.kotlin.anyOrNull<CommunityPost>(),
                org.mockito.kotlin.anyOrNull<CommunityActor>()
            )
        ).thenReturn(expected)

        val actual = service!!.createPost(
            null, CreateCommunityPostRequest(
                "free",
                " 제목 ",
                objectMapper.readTree(
                    """{"type":"doc","content":[{"type":"paragraph","content":[{"type":"text","text":"본문"}]}]}"""
                ),
                1,
                null,
                mutableListOf<@NotNull UUID>()
            )
        )

        val captor = org.mockito.kotlin.argumentCaptor<CommunityPost>()
        Mockito.verify<CommunityPostRepository>(postRepository).save<CommunityPost>(captor.capture())
        Assertions.assertThat(captor.lastValue.title).isEqualTo("제목")
        Assertions.assertThat(captor.lastValue.contentText).isEqualTo("본문")
        Assertions.assertThat(captor.lastValue.contentSchemaVersion).isEqualTo(1)
        Assertions.assertThat<CommunityPostResponse?>(actual).isSameAs(expected)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rejectsInlineImageMissingFromAttachmentIds() {
        val attachmentId: String? = UUID.randomUUID().toString()

        Assertions.assertThatThrownBy(ThrowingCallable {
            service!!.createPost(
                null, CreateCommunityPostRequest(
                    "free",
                    "제목",
                    objectMapper.readTree(
                        """{"type":"doc","content":[{"type":"image","attrs":{"attachmentId":"%s"}}]}""".format(attachmentId)
                    ),
                    1,
                    null,
                    mutableListOf<@NotNull UUID>()
                )
            )
        }).isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_REQUEST")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun createsNoticeWithSeparateKoreanAndEnglishRichTextContents() {
        ReflectionTestUtils.setField(requireNotNull(actor!!.user), "role", UserRole.ADMIN)
        org.mockito.kotlin.whenever(postRepository.save<CommunityPost>(org.mockito.kotlin.anyOrNull<CommunityPost>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val saved = invocation.getArgument<CommunityPost?>(0)
                ReflectionTestUtils.setField(saved, "id", 10L)
                saved
            })
        org.mockito.kotlin.whenever(
            responseMapper.post(
                org.mockito.kotlin.anyOrNull<CommunityPost>(),
                org.mockito.kotlin.anyOrNull<CommunityActor>()
            )
        ).thenReturn(Mockito.mock<CommunityPostResponse>(CommunityPostResponse::class.java))
        val ko = CommunityNoticeContentRequest("공지", document("내용"), 1)
        val en = CommunityNoticeContentRequest("Notice", document("Content"), 1)

        service!!.createPost(
            null, CreateCommunityPostRequest(
                "notices",
                null,
                null,
                null,
                java.util.Map.of<@NotBlank String, @NotNull @Valid CommunityNoticeContentRequest>("ko", ko, "en", en),
                mutableListOf<@NotNull UUID>()
            )
        )

        Mockito.verify<CommunityNoticeContentRepository>(noticeContentRepository).saveAll<CommunityNoticeContent>(
            org.mockito.kotlin.argThat<Iterable<CommunityNoticeContent>>(ArgumentMatcher { values: Iterable<CommunityNoticeContent> ->
                val contents = values as MutableList<*>
                contents.size == 2
            })
        )
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun rejectsNoticeContentsForGeneralPost() {
        val localized = CommunityNoticeContentRequest("공지", document("내용"), 1)

        Assertions.assertThatThrownBy(ThrowingCallable {
            service!!.createPost(
                null, CreateCommunityPostRequest(
                    "free",
                    "제목",
                    document("본문"),
                    1,
                    java.util.Map.of<@NotBlank String, @NotNull @Valid CommunityNoticeContentRequest>("ko", localized),
                    mutableListOf<@NotNull UUID>()
                )
            )
        }).isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_INVALID_REQUEST")
    }

    private fun post(id: Long?): CommunityPost {
        val post = post(user(2L))
        ReflectionTestUtils.setField(post, "id", id)
        return post
    }

    private fun comment(
        id: Long?,
        post: CommunityPost?,
        parent: CommunityComment?,
        depth: Short
    ): CommunityComment {
        val comment = CommunityComment(post, parent, user(2L), depth, "content")
        ReflectionTestUtils.setField(comment, "id", id)
        return comment
    }

    private fun user(id: Long?): UserAccount {
        val user = UserAccount(
            "sub-" + id, id.toString() + "@example.com", true, "user-" + id, "User", null, Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", id)
        return user
    }

    private fun post(author: UserAccount?): CommunityPost {
        return CommunityPost(
            CommunityCategory.FREE,
            author,
            "title",
            objectMapper.createObjectNode().put("type", "doc"),
            "content",
            1
        )
    }

    private fun document(text: String?): JsonNode? {
        return objectMapper.createObjectNode()
            .put("type", "doc")
            .set(
                "content", objectMapper.createArrayNode().add(
                    objectMapper.createObjectNode()
                        .put("type", "paragraph")
                        .set(
                            "content", objectMapper.createArrayNode().add(
                                objectMapper.createObjectNode().put("type", "text").put("text", text)
                            )
                        )
                )
            )
    }
}
