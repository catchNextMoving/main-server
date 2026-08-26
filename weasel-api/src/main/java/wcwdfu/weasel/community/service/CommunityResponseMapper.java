package wcwdfu.weasel.community.service;

import java.util.List;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.community.api.response.CommunityCommentResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection;

@Component
public class CommunityResponseMapper {

    private final CommunityPostResponseAssembler postAssembler;
    private final CommunityCommentResponseAssembler commentAssembler;

    public CommunityResponseMapper(
        CommunityPostResponseAssembler postAssembler,
        CommunityCommentResponseAssembler commentAssembler
    ) {
        this.postAssembler = postAssembler;
        this.commentAssembler = commentAssembler;
    }

    public CommunityPostResponse post(CommunityPost post, CommunityActor actor) {
        return postAssembler.post(post, actor);
    }

    public List<CommunityPostSummaryResponse> summaries(
        List<CommunityPostSummaryProjection> posts,
        CommunityActor actor
    ) {
        return postAssembler.summaries(posts, actor);
    }

    public CommunityCommentResponse comment(CommunityComment comment, CommunityActor actor) {
        return commentAssembler.comment(comment, actor);
    }

    public List<CommunityCommentResponse> comments(List<CommunityComment> comments, CommunityActor actor) {
        return commentAssembler.comments(comments, actor);
    }
}
