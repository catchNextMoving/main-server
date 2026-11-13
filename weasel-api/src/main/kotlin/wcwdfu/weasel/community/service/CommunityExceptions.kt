package wcwdfu.weasel.community.service

import org.springframework.http.HttpStatus

object CommunityExceptions {
    fun postNotFound(): CommunityApiException {
        return CommunityApiException(HttpStatus.NOT_FOUND, "COMMUNITY_POST_NOT_FOUND", "게시글을 찾을 수 없습니다.")
    }

    fun commentNotFound(): CommunityApiException {
        return CommunityApiException(HttpStatus.NOT_FOUND, "COMMUNITY_COMMENT_NOT_FOUND", "댓글을 찾을 수 없습니다.")
    }

    fun commentDeleted(): CommunityApiException {
        return CommunityApiException(HttpStatus.CONFLICT, "COMMUNITY_COMMENT_DELETED", "삭제된 댓글입니다.")
    }
}
