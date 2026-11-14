package wcwdfu.weasel.community.service

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.community.infra.CommunityPostRepository

@Service
class CommunityPostViewService(private val postRepository: CommunityPostRepository) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordView(postId: Long?) {
        if (postRepository.incrementViewCount(postId) == 0) {
            throw CommunityApiException(
                HttpStatus.NOT_FOUND, "COMMUNITY_POST_NOT_FOUND", "게시글을 찾을 수 없습니다."
            )
        }
    }
}
