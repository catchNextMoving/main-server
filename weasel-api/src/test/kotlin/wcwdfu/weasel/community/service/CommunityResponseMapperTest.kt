package wcwdfu.weasel.community.service

import java.util.Arrays
import java.util.UUID
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostAttachment
import wcwdfu.weasel.community.domain.CommunityPostBookmark
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository
import wcwdfu.weasel.community.infra.CommunityPostAttachmentCountProjection
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.api.response.CommunityImageAttachmentResponse
import wcwdfu.weasel.community.api.response.CommunityNoticeSummaryResponse
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse
import wcwdfu.weasel.community.domain.*
import wcwdfu.weasel.community.infra.*
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.domain.UserStatus
import java.lang.reflect.RecordComponent
import java.time.Instant
import java.util.*

class CommunityResponseMapperTest {
    private val noticeContentRepository: CommunityNoticeContentRepository =
        Mockito.mock<CommunityNoticeContentRepository>(
            CommunityNoticeContentRepository::class.java
        )
    private val attachmentRepository: CommunityPostAttachmentRepository =
        Mockito.mock<CommunityPostAttachmentRepository>(
            CommunityPostAttachmentRepository::class.java
        )
    private val postReactionRepository: CommunityPostReactionRepository =
        Mockito.mock<CommunityPostReactionRepository>(
            CommunityPostReactionRepository::class.java
        )
    private val commentReactionRepository: CommunityCommentReactionRepository =
        Mockito.mock<CommunityCommentReactionRepository>(
            CommunityCommentReactionRepository::class.java
        )
    private val bookmarkRepository: CommunityPostBookmarkRepository = Mockito.mock<CommunityPostBookmarkRepository>(
        CommunityPostBookmarkRepository::class.java
    )
    private var mapper: CommunityResponseMapper? = null

    @BeforeEach
    fun setUp() {
        mapper = CommunityResponseMapper(
            CommunityPostResponseAssembler(
                noticeContentRepository, attachmentRepository, postReactionRepository, bookmarkRepository
            ),
            CommunityCommentResponseAssembler(commentReactionRepository)
        )
        org.mockito.kotlin.whenever(noticeContentRepository.findAllByPostIdIn(org.mockito.kotlin.anyOrNull<MutableCollection<Long>>()))
            .thenReturn(mutableListOf<CommunityNoticeContent>())
        org.mockito.kotlin.whenever(
            noticeContentRepository.findSummariesByPostIdIn(
                org.mockito.kotlin.anyOrNull<MutableCollection<Long>>()
            )
        ).thenReturn(mutableListOf<CommunityNoticeSummaryProjection>())
        org.mockito.kotlin.whenever(
            postReactionRepository.findAllByPostIdInAndUserId(
                org.mockito.kotlin.anyOrNull<MutableCollection<Long>>(),
                org.mockito.kotlin.anyOrNull<Long>()
            )
        ).thenReturn(mutableListOf<CommunityPostReaction>())
        org.mockito.kotlin.whenever(
            commentReactionRepository.findAllByCommentIdInAndUserId(
                org.mockito.kotlin.anyOrNull<MutableCollection<Long>>(),
                org.mockito.kotlin.anyOrNull<Long>()
            )
        ).thenReturn(mutableListOf<CommunityCommentReaction>())
        org.mockito.kotlin.whenever(
            bookmarkRepository.findAllByPostIdInAndUserId(
                org.mockito.kotlin.anyOrNull<MutableCollection<Long>>(),
                org.mockito.kotlin.anyOrNull<Long>()
            )
        ).thenReturn(mutableListOf<CommunityPostBookmark>())
        org.mockito.kotlin.whenever(
            attachmentRepository.countByPostIdIn(
                org.mockito.kotlin.anyOrNull<MutableCollection<Long>>()
            )
        ).thenReturn(mutableListOf<CommunityPostAttachmentCountProjection>())
    }

    @Test
    fun postMarksTheAuthenticatedAuthorAndIncludesAttachmentMetadata() {
        val author = user(1L)
        val post = post(author)
        ReflectionTestUtils.setField(post, "id", 10L)
        val attachment = CommunityPostAttachment(
            UUID.randomUUID(), author, "LOCAL", "community/image.png",
            "image.png", "image/png", 4096L
        )
        attachment.attachTo(post, 0)
        org.mockito.kotlin.whenever(
            attachmentRepository.findAllByPostIdInOrderBySortOrderAsc(
                org.mockito.kotlin.anyOrNull<MutableCollection<Long>>()
            )
        ).thenReturn(
            java.util.List.of<CommunityPostAttachment>(attachment)
        )
        org.mockito.kotlin.whenever(
            bookmarkRepository.findAllByPostIdInAndUserId(
                mutableListOf<Long>(
                    10L
                ), 1L
            )
        )
            .thenReturn(java.util.List.of<CommunityPostBookmark>(CommunityPostBookmark(post, author)))

        val response = mapper!!.post(post, CommunityActor(author))

        Assertions.assertThat(response!!.isAuthor).isTrue()
        Assertions.assertThat(response.isBookmarked).isTrue()
        Assertions.assertThat<CommunityImageAttachmentResponse?>(response.imageAttachments).singleElement().satisfies(
            ThrowingConsumer { image: CommunityImageAttachmentResponse ->
                Assertions.assertThat(image.contentType).isEqualTo("image/png")
                Assertions.assertThat(image.size).isEqualTo(4096L)
                Assertions.assertThat(image.sortOrder).isZero()
            })
    }

    @Test
    fun postDoesNotMarkAnotherAuthenticatedUserAsAuthor() {
        val author = user(1L)
        val post = post(author)
        ReflectionTestUtils.setField(post, "id", 10L)
        org.mockito.kotlin.whenever(
            attachmentRepository.findAllByPostIdInOrderBySortOrderAsc(
                org.mockito.kotlin.anyOrNull<MutableCollection<Long>>()
            )
        ).thenReturn(mutableListOf<CommunityPostAttachment>())

        val response = mapper!!.post(post, CommunityActor(user(2L)))

        Assertions.assertThat(response!!.isAuthor).isFalse()
    }

    @Test
    fun commentMarksOnlyTheAuthenticatedAuthor() {
        val author = user(1L)
        val post = post(author)
        ReflectionTestUtils.setField(post, "id", 10L)
        val comment = CommunityComment(post, null, author, 0.toShort(), "comment")
        ReflectionTestUtils.setField(comment, "id", 20L)

        val ownResponse = mapper!!.comment(comment, CommunityActor(author))
        val otherResponse = mapper!!.comment(comment, CommunityActor(user(2L)))
        val anonymousResponse = mapper!!.comment(comment, null)

        Assertions.assertThat(ownResponse!!.isAuthor).isTrue()
        Assertions.assertThat(ownResponse.postCategory).isEqualTo("free")
        Assertions.assertThat(otherResponse!!.isAuthor).isFalse()
        Assertions.assertThat(anonymousResponse!!.isAuthor).isFalse()

        comment.delete()
        post.delete()
        val deletedResponse = mapper!!.comment(comment, CommunityActor(author))
        Assertions.assertThat(deletedResponse!!.isDeleted).isTrue()
        Assertions.assertThat(deletedResponse.isPostDeleted).isTrue()
        val json = tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build()
            .writeValueAsString(deletedResponse)
        Assertions.assertThat(json).contains("\"isDeleted\":true", "\"isPostDeleted\":true").doesNotContain("\"deleted\":")
    }

    @Test
    fun listSummaryExposesAttachmentCountWithoutAttachmentDetails() {
        val post: CommunityPostSummaryProjection = Mockito.mock<CommunityPostSummaryProjection>(
            CommunityPostSummaryProjection::class.java
        )
        val attachmentCount: CommunityPostAttachmentCountProjection =
            Mockito.mock<CommunityPostAttachmentCountProjection>(CommunityPostAttachmentCountProjection::class.java)
        val author: CommunityPostSummaryProjection.AuthorProjection =
            Mockito.mock<CommunityPostSummaryProjection.AuthorProjection>(CommunityPostSummaryProjection.AuthorProjection::class.java)
        org.mockito.kotlin.whenever(post.id).thenReturn(10L)
        org.mockito.kotlin.whenever(post.category).thenReturn(CommunityCategory.FREE)
        org.mockito.kotlin.whenever(post.author).thenReturn(author)
        org.mockito.kotlin.whenever(post.title).thenReturn("title")
        org.mockito.kotlin.whenever(post.contentText).thenReturn("preview")
        org.mockito.kotlin.whenever(post.createdAt).thenReturn(Instant.now())
        org.mockito.kotlin.whenever(post.updatedAt).thenReturn(Instant.now())
        org.mockito.kotlin.whenever(author.id).thenReturn(1L)
        org.mockito.kotlin.whenever(author.nickname).thenReturn("author")
        org.mockito.kotlin.whenever(author.status).thenReturn(UserStatus.ACTIVE)
        org.mockito.kotlin.whenever(author.role).thenReturn(UserRole.USER)
        org.mockito.kotlin.whenever(attachmentCount.postId).thenReturn(10L)
        org.mockito.kotlin.whenever(attachmentCount.attachmentCount).thenReturn(2L)
        org.mockito.kotlin.whenever(
            attachmentRepository.countByPostIdIn(
                mutableListOf<Long>(10L)
            )
        ).thenReturn(
            java.util.List.of<CommunityPostAttachmentCountProjection>(attachmentCount)
        )

        val response: CommunityPostSummaryResponse =
            mapper!!.summaries(java.util.List.of<CommunityPostSummaryProjection>(post), null)!!.first()
        val fields = Arrays.stream<RecordComponent?>(CommunityPostSummaryResponse::class.java.getRecordComponents())
            .map<String> { component: RecordComponent -> component.getName() }
            .toList()

        Assertions.assertThat(response.contentText).isEqualTo("preview")
        Assertions.assertThat(response.imageAttachmentCount).isEqualTo(2L)
        Assertions.assertThat<String?>(fields)
            .doesNotContain("contentDocument", "contentSchemaVersion", "imageAttachments")
    }

    @Test
    fun deletedSummaryKeepsStateWithoutExposingDeletedContent() {
        val post: CommunityPostSummaryProjection = Mockito.mock<CommunityPostSummaryProjection>(
            CommunityPostSummaryProjection::class.java
        )
        val author: CommunityPostSummaryProjection.AuthorProjection =
            Mockito.mock<CommunityPostSummaryProjection.AuthorProjection>(CommunityPostSummaryProjection.AuthorProjection::class.java)
        org.mockito.kotlin.whenever(post.id).thenReturn(10L)
        org.mockito.kotlin.whenever(post.category).thenReturn(CommunityCategory.FREE)
        org.mockito.kotlin.whenever(post.author).thenReturn(author)
        org.mockito.kotlin.whenever(post.title).thenReturn("deleted title")
        org.mockito.kotlin.whenever(post.contentText).thenReturn("deleted content")
        org.mockito.kotlin.whenever(post.createdAt).thenReturn(Instant.now())
        org.mockito.kotlin.whenever(post.updatedAt).thenReturn(Instant.now())
        org.mockito.kotlin.whenever(post.deletedAt).thenReturn(Instant.now())
        org.mockito.kotlin.whenever(author.id).thenReturn(1L)
        org.mockito.kotlin.whenever(author.nickname).thenReturn("author")
        org.mockito.kotlin.whenever(author.status).thenReturn(UserStatus.ACTIVE)
        org.mockito.kotlin.whenever(author.role).thenReturn(UserRole.USER)

        val response: CommunityPostSummaryResponse =
            mapper!!.summaries(java.util.List.of<CommunityPostSummaryProjection>(post), null)!!.first()

        Assertions.assertThat(response.isDeleted).isTrue()
        val json = tools.jackson.databind.json.JsonMapper.builder().findAndAddModules().build()
            .writeValueAsString(response)
        Assertions.assertThat(json).contains("\"isDeleted\":true", "\"isPinned\":false")
            .doesNotContain("\"deleted\":", "\"pinned\":")
        Assertions.assertThat(response.title).isNull()
        Assertions.assertThat(response.contentText).isNull()
        Assertions.assertThat<String?, CommunityNoticeSummaryResponse?>(response.noticeContents).isEmpty()
        Assertions.assertThat(response.imageAttachmentCount).isZero()
    }

    private fun user(id: Long?): UserAccount {
        val account = UserAccount(
            "sub-" + id, id.toString() + "@example.com", true, "user-" + id, "User", null, Instant.now()
        )
        ReflectionTestUtils.setField(account, "id", id)
        return account
    }

    private fun post(author: UserAccount?): CommunityPost {
        return CommunityPost(
            CommunityCategory.FREE,
            author,
            "title",
            ObjectMapper().createObjectNode().put("type", "doc"),
            "content",
            1
        )
    }
}
