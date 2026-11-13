package wcwdfu.weasel.community.service

import org.springframework.stereotype.Component
import wcwdfu.weasel.community.api.response.CommunityCommentResponse
import wcwdfu.weasel.community.api.response.CommunityPostResponse
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection

@Component
class CommunityResponseMapper(
    private val postAssembler: CommunityPostResponseAssembler,
    private val commentAssembler: CommunityCommentResponseAssembler
) {
    fun post(post: CommunityPost?, actor: CommunityActor?): CommunityPostResponse? {
        return postAssembler.post(post!!, actor)
    }

    fun summaries(
        posts: MutableList<CommunityPostSummaryProjection>,
        actor: CommunityActor?
    ): MutableList<CommunityPostSummaryResponse>? { return postAssembler.summaries(posts, actor) }

    fun comment(comment: CommunityComment?, actor: CommunityActor?): CommunityCommentResponse? {
        return commentAssembler.comment(comment!!, actor)
    }

    fun comments(
        comments: MutableList<CommunityComment>,
        actor: CommunityActor?
    ): MutableList<CommunityCommentResponse>? { return commentAssembler.comments(comments, actor) }
}
