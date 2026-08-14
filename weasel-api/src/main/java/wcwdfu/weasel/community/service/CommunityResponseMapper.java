package wcwdfu.weasel.community.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.community.api.response.CommunityAuthorResponse;
import wcwdfu.weasel.community.api.response.CommunityCommentResponse;
import wcwdfu.weasel.community.api.response.CommunityImageAttachmentResponse;
import wcwdfu.weasel.community.api.response.CommunityNoticeContentResponse;
import wcwdfu.weasel.community.api.response.CommunityNoticeSummaryResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityCommentReaction;
import wcwdfu.weasel.community.domain.CommunityNoticeContent;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostAttachment;
import wcwdfu.weasel.community.domain.CommunityPostReaction;
import wcwdfu.weasel.community.infra.CommunityCommentReactionRepository;
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository;
import wcwdfu.weasel.community.infra.CommunityNoticeSummaryProjection;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentCountProjection;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository;
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository;
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;

@Component
public class CommunityResponseMapper {
    private final CommunityNoticeContentRepository noticeContentRepository;
    private final CommunityPostAttachmentRepository attachmentRepository;
    private final CommunityPostReactionRepository postReactionRepository;
    private final CommunityCommentReactionRepository commentReactionRepository;

    public CommunityResponseMapper(
        CommunityNoticeContentRepository noticeContentRepository,
        CommunityPostAttachmentRepository attachmentRepository,
        CommunityPostReactionRepository postReactionRepository,
        CommunityCommentReactionRepository commentReactionRepository
    ) {
        this.noticeContentRepository = noticeContentRepository;
        this.attachmentRepository = attachmentRepository;
        this.postReactionRepository = postReactionRepository;
        this.commentReactionRepository = commentReactionRepository;
    }

    public CommunityPostResponse post(CommunityPost post, CommunityActor actor) {
        return postDetails(List.of(post), actor).getFirst();
    }

    public List<CommunityPostSummaryResponse> summaries(
        List<CommunityPostSummaryProjection> posts,
        CommunityActor actor
    ) {
        if (posts.isEmpty()) return List.of();
        List<Long> ids = posts.stream().map(CommunityPostSummaryProjection::getId).toList();
        Map<Long, List<CommunityNoticeSummaryProjection>> noticeContents = noticeContentRepository
            .findSummariesByPostIdIn(ids).stream()
            .collect(Collectors.groupingBy(CommunityNoticeSummaryProjection::getPostId));
        Map<Long, Long> attachmentCounts = attachmentRepository.countByPostIdIn(ids).stream()
            .collect(Collectors.toMap(
                CommunityPostAttachmentCountProjection::getPostId,
                CommunityPostAttachmentCountProjection::getAttachmentCount
            ));
        Map<Long, CommunityPostReaction> reactions = actor == null ? Map.of() : postReactionRepository
            .findAllByPostIdInAndUserId(ids, actor.userId()).stream()
            .collect(Collectors.toMap(value -> value.getPost().getId(), Function.identity()));

        return posts.stream().map(post -> {
            Map<String, CommunityNoticeSummaryResponse> noticeResponses = new LinkedHashMap<>();
            for (CommunityNoticeSummaryProjection content : noticeContents.getOrDefault(post.getId(), List.of())) {
                noticeResponses.put(
                    content.getLocale(),
                    new CommunityNoticeSummaryResponse(content.getTitle(), content.getContentText())
                );
            }
            CommunityPostReaction reaction = reactions.get(post.getId());
            boolean isAuthor = actor != null && actor.userId().equals(post.getAuthor().getId());
            CommunityPostSummaryProjection.AuthorProjection author = post.getAuthor();
            return new CommunityPostSummaryResponse(
                post.getId().toString(),
                post.getCategory().apiValue(),
                new CommunityAuthorResponse(
                    author.getId().toString(),
                    author.getStatus() == UserStatus.DELETED ? "탈퇴한 사용자" : author.getNickname(),
                    author.getRole() == UserRole.ADMIN ? "admin" : "member"
                ),
                post.getTitle(),
                post.getContentText(),
                Map.copyOf(noticeResponses),
                post.getCreatedAt(),
                post.getUpdatedAt(),
                post.getViewCount(),
                post.getCommentCount(),
                attachmentCounts.getOrDefault(post.getId(), 0L),
                post.getLikeCount(),
                post.getDislikeCount(),
                reaction == null ? null : reaction.getReactionType().apiValue(),
                isAuthor,
                post.getPinned()
            );
        }).toList();
    }

    private List<CommunityPostResponse> postDetails(List<CommunityPost> posts, CommunityActor actor) {
        if (posts.isEmpty()) return List.of();
        List<Long> ids = posts.stream().map(CommunityPost::getId).toList();
        Map<Long, List<CommunityNoticeContent>> noticeContents = noticeContentRepository.findAllByPostIdIn(ids)
            .stream().collect(Collectors.groupingBy(value -> value.getPost().getId()));
        Map<Long, List<CommunityPostAttachment>> attachments = attachmentRepository
            .findAllByPostIdInOrderBySortOrderAsc(ids).stream()
            .collect(Collectors.groupingBy(value -> value.getPost().getId()));
        Map<Long, CommunityPostReaction> reactions = actor == null ? Map.of() : postReactionRepository
            .findAllByPostIdInAndUserId(ids, actor.userId()).stream()
            .collect(Collectors.toMap(value -> value.getPost().getId(), Function.identity()));

        List<CommunityPostResponse> responses = new ArrayList<>();
        for (CommunityPost post : posts) {
            Map<String, CommunityNoticeContentResponse> noticeResponses = new LinkedHashMap<>();
            for (CommunityNoticeContent content : noticeContents.getOrDefault(post.getId(), List.of())) {
                noticeResponses.put(
                    content.getLocale(),
                    new CommunityNoticeContentResponse(
                        content.getTitle(),
                        content.getContentDocument(),
                        content.getContentText(),
                        content.getContentSchemaVersion()
                    )
                );
            }
            List<CommunityImageAttachmentResponse> attachmentResponses = attachments
                .getOrDefault(post.getId(), List.of()).stream()
                .map(value -> new CommunityImageAttachmentResponse(
                    value.getId().toString(), value.getOriginalFileName(), CommunityAttachmentService.contentUrl(value.getId()),
                    value.getContentType(), value.getFileSizeBytes(), value.getSortOrder()
                )).toList();
            CommunityPostReaction reaction = reactions.get(post.getId());
            boolean isAuthor = actor != null && actor.userId().equals(post.getAuthor().getId());
            responses.add(new CommunityPostResponse(
                post.getId().toString(), post.getCategory().apiValue(), CommunityAuthorResponse.from(post.getAuthor()),
                post.getTitle(), post.getContentDocument(), post.getContentText(), post.getContentSchemaVersion(),
                Map.copyOf(noticeResponses), post.getCreatedAt(), post.getUpdatedAt(),
                post.getViewCount(), post.getCommentCount(), post.getLikeCount(), post.getDislikeCount(),
                reaction == null ? null : reaction.getReactionType().apiValue(), isAuthor,
                post.isPinned(), attachmentResponses
            ));
        }
        return List.copyOf(responses);
    }

    public CommunityCommentResponse comment(CommunityComment comment, CommunityActor actor) {
        return comments(List.of(comment), actor).getFirst();
    }

    public List<CommunityCommentResponse> comments(List<CommunityComment> comments, CommunityActor actor) {
        if (comments.isEmpty()) return List.of();
        Collection<Long> ids = comments.stream().map(CommunityComment::getId).toList();
        Map<Long, CommunityCommentReaction> reactions = actor == null ? Map.of() : commentReactionRepository
            .findAllByCommentIdInAndUserId(ids, actor.userId()).stream()
            .collect(Collectors.toMap(value -> value.getComment().getId(), Function.identity()));
        return comments.stream().map(comment -> {
            CommunityCommentReaction reaction = reactions.get(comment.getId());
            boolean isAuthor = actor != null && actor.userId().equals(comment.getAuthor().getId());
            return new CommunityCommentResponse(
                comment.getId().toString(), comment.getPost().getId().toString(),
                comment.getParentComment() == null ? null : comment.getParentComment().getId().toString(),
                comment.getDepth(), CommunityAuthorResponse.from(comment.getAuthor()),
                comment.isDeleted() ? null : comment.getContent(), comment.getCreatedAt(),
                comment.getEditedAt(),
                comment.getLikeCount(), comment.getDislikeCount(),
                reaction == null ? null : reaction.getReactionType().apiValue(), isAuthor, comment.isDeleted()
            );
        }).toList();
    }
}
