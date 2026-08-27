package wcwdfu.weasel.community.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.community.api.response.CommunityAuthorResponse;
import wcwdfu.weasel.community.api.response.CommunityImageAttachmentResponse;
import wcwdfu.weasel.community.api.response.CommunityNoticeContentResponse;
import wcwdfu.weasel.community.api.response.CommunityNoticeSummaryResponse;
import wcwdfu.weasel.community.api.response.CommunityPostResponse;
import wcwdfu.weasel.community.api.response.CommunityPostSummaryResponse;
import wcwdfu.weasel.community.domain.CommunityNoticeContent;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostAttachment;
import wcwdfu.weasel.community.domain.CommunityPostBookmark;
import wcwdfu.weasel.community.domain.CommunityPostReaction;
import wcwdfu.weasel.community.infra.CommunityNoticeContentRepository;
import wcwdfu.weasel.community.infra.CommunityNoticeSummaryProjection;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentCountProjection;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository;
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository;
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository;
import wcwdfu.weasel.community.infra.CommunityPostSummaryProjection;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;

@Component
public class CommunityPostResponseAssembler {

    private final CommunityNoticeContentRepository noticeContentRepository;
    private final CommunityPostAttachmentRepository attachmentRepository;
    private final CommunityPostReactionRepository reactionRepository;
    private final CommunityPostBookmarkRepository bookmarkRepository;

    public CommunityPostResponseAssembler(
        CommunityNoticeContentRepository noticeContentRepository,
        CommunityPostAttachmentRepository attachmentRepository,
        CommunityPostReactionRepository reactionRepository,
        CommunityPostBookmarkRepository bookmarkRepository
    ) {
        this.noticeContentRepository = noticeContentRepository;
        this.attachmentRepository = attachmentRepository;
        this.reactionRepository = reactionRepository;
        this.bookmarkRepository = bookmarkRepository;
    }

    public CommunityPostResponse post(CommunityPost post, CommunityActor actor) {
        return details(List.of(post), actor).getFirst();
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
        Map<Long, CommunityPostReaction> reactions = actor == null ? Map.of() : reactionRepository
            .findAllByPostIdInAndUserId(ids, actor.userId()).stream()
            .collect(Collectors.toMap(value -> value.getPost().getId(), Function.identity()));
        Set<Long> bookmarkedPostIds = bookmarkedPostIds(ids, actor);

        return posts.stream().map(post -> {
            boolean isDeleted = post.getDeletedAt() != null;
            Map<String, CommunityNoticeSummaryResponse> noticeResponses = new LinkedHashMap<>();
            if (!isDeleted) {
                for (CommunityNoticeSummaryProjection content : noticeContents.getOrDefault(post.getId(), List.of())) {
                    noticeResponses.put(
                        content.getLocale(),
                        new CommunityNoticeSummaryResponse(content.getTitle(), content.getContentText())
                    );
                }
            }
            CommunityPostReaction reaction = reactions.get(post.getId());
            boolean isAuthor = actor != null && actor.userId().equals(post.getAuthor().getId());
            CommunityPostSummaryProjection.AuthorProjection author = post.getAuthor();
            return new CommunityPostSummaryResponse(
                post.getId().toString(), post.getCategory().apiValue(),
                new CommunityAuthorResponse(
                    author.getId().toString(),
                    author.getStatus() == UserStatus.DELETED ? "탈퇴한 사용자" : author.getNickname(),
                    author.getRole() == UserRole.ADMIN ? "admin" : "member"
                ),
                isDeleted ? null : post.getTitle(), isDeleted ? null : post.getContentText(),
                Map.copyOf(noticeResponses), post.getCreatedAt(), post.getUpdatedAt(),
                post.getViewCount(), post.getCommentCount(),
                isDeleted ? 0L : attachmentCounts.getOrDefault(post.getId(), 0L),
                post.getLikeCount(), post.getDislikeCount(),
                reaction == null ? null : reaction.getReactionType().apiValue(),
                bookmarkedPostIds.contains(post.getId()), isAuthor, post.getPinned(), isDeleted
            );
        }).toList();
    }

    private List<CommunityPostResponse> details(List<CommunityPost> posts, CommunityActor actor) {
        if (posts.isEmpty()) return List.of();
        List<Long> ids = posts.stream().map(CommunityPost::getId).toList();
        Map<Long, List<CommunityNoticeContent>> noticeContents = noticeContentRepository.findAllByPostIdIn(ids)
            .stream().collect(Collectors.groupingBy(value -> value.getPost().getId()));
        Map<Long, List<CommunityPostAttachment>> attachments = attachmentRepository
            .findAllByPostIdInOrderBySortOrderAsc(ids).stream()
            .collect(Collectors.groupingBy(value -> value.getPost().getId()));
        Map<Long, CommunityPostReaction> reactions = actor == null ? Map.of() : reactionRepository
            .findAllByPostIdInAndUserId(ids, actor.userId()).stream()
            .collect(Collectors.toMap(value -> value.getPost().getId(), Function.identity()));
        Set<Long> bookmarkedPostIds = bookmarkedPostIds(ids, actor);

        List<CommunityPostResponse> responses = new ArrayList<>();
        for (CommunityPost post : posts) {
            Map<String, CommunityNoticeContentResponse> noticeResponses = new LinkedHashMap<>();
            for (CommunityNoticeContent content : noticeContents.getOrDefault(post.getId(), List.of())) {
                noticeResponses.put(
                    content.getLocale(),
                    new CommunityNoticeContentResponse(
                        content.getTitle(), content.getContentDocument(), content.getContentText(),
                        content.getContentSchemaVersion()
                    )
                );
            }
            List<CommunityImageAttachmentResponse> attachmentResponses = attachments
                .getOrDefault(post.getId(), List.of()).stream()
                .map(value -> new CommunityImageAttachmentResponse(
                    value.getId().toString(), value.getOriginalFileName(),
                    CommunityAttachmentService.contentUrl(value.getId()), value.getContentType(),
                    value.getFileSizeBytes(), value.getSortOrder()
                )).toList();
            CommunityPostReaction reaction = reactions.get(post.getId());
            boolean isAuthor = actor != null && actor.userId().equals(post.getAuthor().getId());
            responses.add(new CommunityPostResponse(
                post.getId().toString(), post.getCategory().apiValue(), CommunityAuthorResponse.from(post.getAuthor()),
                post.getTitle(), post.getContentDocument(), post.getContentText(), post.getContentSchemaVersion(),
                Map.copyOf(noticeResponses), post.getCreatedAt(), post.getUpdatedAt(),
                post.getViewCount(), post.getCommentCount(), post.getLikeCount(), post.getDislikeCount(),
                reaction == null ? null : reaction.getReactionType().apiValue(),
                bookmarkedPostIds.contains(post.getId()), isAuthor, post.isPinned(), attachmentResponses
            ));
        }
        return List.copyOf(responses);
    }

    private Set<Long> bookmarkedPostIds(Collection<Long> postIds, CommunityActor actor) {
        if (actor == null || postIds.isEmpty()) return Set.of();
        return bookmarkRepository.findAllByPostIdInAndUserId(postIds, actor.userId()).stream()
            .map(CommunityPostBookmark::getPost)
            .map(CommunityPost::getId)
            .collect(Collectors.toSet());
    }
}
