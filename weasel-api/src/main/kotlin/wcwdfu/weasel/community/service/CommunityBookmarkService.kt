package wcwdfu.weasel.community.service

import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.community.api.response.CommunityPostResponse
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostBookmark
import wcwdfu.weasel.community.infra.CommunityPostBookmarkRepository
import wcwdfu.weasel.community.infra.CommunityPostRepository
import java.util.function.Consumer
import java.util.function.Supplier

@Service
class CommunityBookmarkService(
    private val postRepository: CommunityPostRepository,
    private val bookmarkRepository: CommunityPostBookmarkRepository,
    private val actorResolver: CommunityActorResolver,
    private val responseMapper: CommunityResponseMapper
) {
    @Transactional
    fun bookmark(principal: OAuth2User?, postId: Long?): CommunityPostResponse? {
        val actor = actorResolver.require(principal)
        val post = activePost(postId)
        bookmarkRepository.insertIgnore(postId, actor.userId())
        return responseMapper.post(post, actor)
    }

    @Transactional
    fun deleteBookmark(principal: OAuth2User?, postId: Long?) {
        val actor = actorResolver.require(principal)
        bookmarkRepository.findByPostIdAndUserId(postId, actor.userId())
            .ifPresent(Consumer { entity: CommunityPostBookmark -> bookmarkRepository.delete(entity) })
    }

    private fun activePost(postId: Long?): CommunityPost? {
        return postRepository.findByIdAndDeletedAtIsNull(postId)
            .orElseThrow<CommunityApiException>(Supplier { CommunityExceptions.postNotFound() })
    }
}
