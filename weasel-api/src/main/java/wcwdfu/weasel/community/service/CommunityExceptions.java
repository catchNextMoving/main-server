package wcwdfu.weasel.community.service;

import org.springframework.http.HttpStatus;

final class CommunityExceptions {
    private CommunityExceptions() {
    }

    static CommunityApiException postNotFound() {
        return new CommunityApiException(HttpStatus.NOT_FOUND, "COMMUNITY_POST_NOT_FOUND", "게시글을 찾을 수 없습니다.");
    }

    static CommunityApiException commentNotFound() {
        return new CommunityApiException(HttpStatus.NOT_FOUND, "COMMUNITY_COMMENT_NOT_FOUND", "댓글을 찾을 수 없습니다.");
    }

    static CommunityApiException commentDeleted() {
        return new CommunityApiException(HttpStatus.CONFLICT, "COMMUNITY_COMMENT_DELETED", "삭제된 댓글입니다.");
    }
}
