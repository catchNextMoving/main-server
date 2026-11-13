package wcwdfu.weasel.community.service

import wcwdfu.weasel.community.api.response.CommunityAuthorResponse
import wcwdfu.weasel.community.api.response.CommunityImageAttachmentResponse
import wcwdfu.weasel.community.api.response.CommunityNoticeContentResponse
import wcwdfu.weasel.community.api.response.CommunityNoticeSummaryResponse
import wcwdfu.weasel.community.api.response.CommunityPostResponse
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse
import wcwdfu.weasel.community.domain.CommunityNoticeContent
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostAttachment
import wcwdfu.weasel.community.domain.CommunityPostBookmark
import wcwdfu.weasel.community.domain.CommunityPostReaction
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository
import wcwdfu.weasel.community.infra.CommunityNoticeSummaryProjection
import wcwdfu.weasel.community.infra.CommunityPostAttachmentCountProjection
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection

import org.springframework.stereotype.Component
import wcwdfu.weasel.community.api.response.*
import wcwdfu.weasel.community.domain.*
import wcwdfu.weasel.community.infra.*
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.domain.UserStatus
import java.util.function.Function
import java.util.stream.Collectors

@Component
class CommunityPostResponseAssembler(
    private val noticeContentRepository: CommunityNoticeContentRepository,
    private val attachmentRepository: CommunityPostAttachmentRepository,
    private val reactionRepository: CommunityPostReactionRepository,
    private val bookmarkRepository: CommunityPostBookmarkRepository
) {
    fun post(post: CommunityPost, actor: CommunityActor?): CommunityPostResponse? {
        return details(java.util.List.of<CommunityPost>(post), actor)!!.first()
    }

    fun summaries(
        posts: MutableList<CommunityPostSummaryProjection>,
        actor: CommunityActor?
    ): MutableList<CommunityPostSummaryResponse> {
        if (posts.isEmpty()) return mutableListOf<CommunityPostSummaryResponse>()
        val ids = posts.stream().map<Long> { obj: CommunityPostSummaryProjection -> obj.id }.toList()
        val noticeContents = noticeContentRepository
            .findSummariesByPostIdIn(ids).stream()
            .collect(Collectors.groupingBy(Function { obj: CommunityNoticeSummaryProjection -> obj.postId }))
        val attachmentCounts = attachmentRepository.countByPostIdIn(ids).stream()
            .collect(
                Collectors.toMap(
                    Function { obj: CommunityPostAttachmentCountProjection -> obj.postId },
                    Function { obj: CommunityPostAttachmentCountProjection -> obj.attachmentCount }
                ))
        val reactions = if (actor == null) java.util.Map.of<Long, CommunityPostReaction>() else reactionRepository
            .findAllByPostIdInAndUserId(ids, actor.userId()).stream()
            .collect(
                Collectors.toMap(
                    Function { value: CommunityPostReaction -> value.post!!.id },
                    Function.identity<CommunityPostReaction?>()
                )
            )
        val bookmarkedPostIds = bookmarkedPostIds(ids, actor)

        return posts.stream().map<CommunityPostSummaryResponse> { post: CommunityPostSummaryProjection ->
            val deleted = post.deletedAt != null
            val noticeResponses: MutableMap<String, CommunityNoticeSummaryResponse> =
                LinkedHashMap<String, CommunityNoticeSummaryResponse>()
            if (!deleted) {
                for (content in noticeContents.getOrDefault(
                    post.id,
                    mutableListOf<wcwdfu.weasel.community.infra.CommunityNoticeSummaryProjection>()
                )!!) {
                    noticeResponses.put(
                        content.locale!!,
                        CommunityNoticeSummaryResponse(content.title, content.contentText)
                    )
                }
            }
            val reaction = reactions.get(post.id)
            val isAuthor = actor != null && actor.userId() == post.author!!.id
            val author = post.author
            CommunityPostSummaryResponse(
                post.id.toString(),
                post.category!!.apiValue(),
                CommunityAuthorResponse(
                    author!!.id.toString(),
                    if (author.status == UserStatus.DELETED) "탈퇴한 사용자" else author.nickname,
                    if (author.role == UserRole.ADMIN) "admin" else "member"
                ),
                if (deleted) null else post.title,
                if (deleted) null else post.contentText,
                java.util.Map.copyOf<String, CommunityNoticeSummaryResponse>(noticeResponses),
                post.createdAt,
                post.updatedAt,
                post.viewCount,
                post.commentCount,
                (if (deleted) 0L else attachmentCounts.getOrDefault(post.id, 0L))!!,
                post.likeCount,
                post.dislikeCount,
                if (reaction == null) null else reaction.reactionType!!.apiValue(),
                bookmarkedPostIds.contains(post.id),
                isAuthor,
                post.pinned,
                deleted
            )
        }.toList()
    }

    private fun details(
        posts: MutableList<CommunityPost>,
        actor: CommunityActor?
    ): MutableList<CommunityPostResponse>? {
        if (posts.isEmpty()) return mutableListOf<CommunityPostResponse>()
        val ids = posts.stream().map<Long> { obj: CommunityPost -> obj.id }.toList()
        val noticeContents = noticeContentRepository.findAllByPostIdIn(ids)
            .stream()
            .collect(Collectors.groupingBy(Function { value: CommunityNoticeContent -> value.post!!.id }))
        val attachments = attachmentRepository
            .findAllByPostIdInOrderBySortOrderAsc(ids).stream()
            .collect(Collectors.groupingBy(Function { value: CommunityPostAttachment -> value.post!!.id }))
        val reactions = if (actor == null) java.util.Map.of<Long, CommunityPostReaction>() else reactionRepository
            .findAllByPostIdInAndUserId(ids, actor.userId()).stream()
            .collect(
                Collectors.toMap(
                    Function { value: CommunityPostReaction -> value.post!!.id },
                    Function.identity<CommunityPostReaction?>()
                )
            )
        val bookmarkedPostIds = bookmarkedPostIds(ids, actor)

        val responses: MutableList<CommunityPostResponse> = ArrayList<CommunityPostResponse>()
        for (post in posts) {
            val noticeResponses: MutableMap<String, CommunityNoticeContentResponse> =
                LinkedHashMap<String, CommunityNoticeContentResponse>()
            for (content in noticeContents.getOrDefault(post.id, mutableListOf<CommunityNoticeContent>())!!) {
                noticeResponses.put(
                    content.locale!!,
                    CommunityNoticeContentResponse(
                        content.title, content.contentDocument, content.contentText,
                        content.contentSchemaVersion
                    )
                )
            }
            val attachmentResponses = attachments
                .getOrDefault(post.id, mutableListOf<wcwdfu.weasel.community.domain.CommunityPostAttachment>())!!
                .stream()
                .map<CommunityImageAttachmentResponse> { value: CommunityPostAttachment ->
                    CommunityImageAttachmentResponse(
                        value.id.toString(), value.originalFileName,
                        CommunityAttachmentService.Companion.contentUrl(value.id), value.contentType,
                        value.fileSizeBytes, value.sortOrder
                    )
                }.toList()
            val reaction = reactions.get(post.id)
            val isAuthor = actor != null && actor.userId() == post.author!!.id
            responses.add(
                CommunityPostResponse(
                    post.id.toString(),
                    post.category!!.apiValue(),
                    CommunityAuthorResponse.from(post.author!!),
                    post.title,
                    post.contentDocument,
                    post.contentText,
                    post.contentSchemaVersion,
                    java.util.Map.copyOf<String, CommunityNoticeContentResponse>(noticeResponses),
                    post.createdAt,
                    post.updatedAt,
                    post.viewCount,
                    post.commentCount,
                    post.likeCount,
                    post.dislikeCount,
                    if (reaction == null) null else reaction.reactionType!!.apiValue(),
                    bookmarkedPostIds.contains(post.id),
                    isAuthor,
                    post.pinned,
                    attachmentResponses
                )
            )
        }
        return java.util.List.copyOf<CommunityPostResponse>(responses)
    }

    private fun bookmarkedPostIds(postIds: MutableCollection<Long>, actor: CommunityActor?): MutableSet<Long> {
        if (actor == null || postIds.isEmpty()) return mutableSetOf<Long>()
        return bookmarkRepository.findAllByPostIdInAndUserId(postIds, actor.userId()).stream()
            .map<CommunityPost> { obj: CommunityPostBookmark -> obj.post }
            .map<Long> { obj: CommunityPost -> obj.id }
            .collect(Collectors.toSet())
    }
}
