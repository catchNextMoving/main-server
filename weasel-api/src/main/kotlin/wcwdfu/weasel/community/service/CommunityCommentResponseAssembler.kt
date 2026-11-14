package wcwdfu.weasel.community.service

import org.springframework.stereotype.Component
import wcwdfu.weasel.community.api.response.CommunityAuthorResponse
import wcwdfu.weasel.community.api.response.CommunityCommentResponse
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityCommentReaction
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository
import java.util.function.Function
import java.util.stream.Collectors

@Component
class CommunityCommentResponseAssembler(private val reactionRepository: CommunityCommentReactionRepository) {
    fun comment(comment: CommunityComment, actor: CommunityActor?): CommunityCommentResponse? {
        return comments(java.util.List.of<CommunityComment>(comment), actor).first()
    }

    fun comments(
        comments: MutableList<CommunityComment>,
        actor: CommunityActor?
    ): MutableList<CommunityCommentResponse> {
        if (comments.isEmpty()) return mutableListOf<CommunityCommentResponse>()
        val ids: MutableCollection<Long> =
            comments.stream().map<Long> { obj: CommunityComment -> obj.id }.toList()
        val reactions = if (actor == null) java.util.Map.of<Long, CommunityCommentReaction>() else reactionRepository
            .findAllByCommentIdInAndUserId(ids, actor.userId()).stream()
            .collect(
                Collectors.toMap(
                    Function { value: CommunityCommentReaction -> value.comment!!.id },
                    Function.identity<CommunityCommentReaction?>()
                )
            )
        return comments.stream().map<CommunityCommentResponse> { comment: CommunityComment ->
            val reaction = reactions.get(comment.id)
            val isAuthor = actor != null && actor.userId() == comment.author!!.id
            CommunityCommentResponse(
                comment.id.toString(), comment.post!!.id.toString(),
                comment.post!!.category!!.apiValue(),
                if (comment.parentComment == null) null else comment.parentComment!!.id.toString(),
                comment.depth.toInt(), CommunityAuthorResponse.from(comment.author!!),
                if (comment.deleted) null else comment.content, comment.createdAt,
                comment.editedAt, comment.likeCount, comment.dislikeCount,
                if (reaction == null) null else reaction.reactionType!!.apiValue(), isAuthor,
                comment.deleted, comment.post!!.deleted
            )
        }.toList()
    }
}
