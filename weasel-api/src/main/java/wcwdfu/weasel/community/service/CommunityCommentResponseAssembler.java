package wcwdfu.weasel.community.service;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.community.api.response.CommunityAuthorResponse;
import wcwdfu.weasel.community.api.response.CommunityCommentResponse;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityCommentReaction;
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository;

@Component
public class CommunityCommentResponseAssembler {

    private final CommunityCommentReactionRepository reactionRepository;

    public CommunityCommentResponseAssembler(CommunityCommentReactionRepository reactionRepository) {
        this.reactionRepository = reactionRepository;
    }

    public CommunityCommentResponse comment(CommunityComment comment, CommunityActor actor) {
        return comments(List.of(comment), actor).getFirst();
    }

    public List<CommunityCommentResponse> comments(List<CommunityComment> comments, CommunityActor actor) {
        if (comments.isEmpty()) return List.of();
        Collection<Long> ids = comments.stream().map(CommunityComment::getId).toList();
        Map<Long, CommunityCommentReaction> reactions = actor == null ? Map.of() : reactionRepository
            .findAllByCommentIdInAndUserId(ids, actor.userId()).stream()
            .collect(Collectors.toMap(value -> value.getComment().getId(), Function.identity()));
        return comments.stream().map(comment -> {
            CommunityCommentReaction reaction = reactions.get(comment.getId());
            boolean isAuthor = actor != null && actor.userId().equals(comment.getAuthor().getId());
            return new CommunityCommentResponse(
                comment.getId().toString(), comment.getPost().getId().toString(),
                comment.getPost().getCategory().apiValue(),
                comment.getParentComment() == null ? null : comment.getParentComment().getId().toString(),
                comment.getDepth(), CommunityAuthorResponse.from(comment.getAuthor()),
                comment.isDeleted() ? null : comment.getContent(), comment.getCreatedAt(),
                comment.getEditedAt(), comment.getLikeCount(), comment.getDislikeCount(),
                reaction == null ? null : reaction.getReactionType().apiValue(), isAuthor,
                comment.isDeleted(), comment.getPost().isDeleted()
            );
        }).toList();
    }
}
