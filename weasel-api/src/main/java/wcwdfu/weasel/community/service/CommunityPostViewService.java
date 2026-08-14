package wcwdfu.weasel.community.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import wcwdfu.weasel.community.infra.CommunityPostRepository;

@Service
public class CommunityPostViewService {
    private final CommunityPostRepository postRepository;

    public CommunityPostViewService(CommunityPostRepository postRepository) {
        this.postRepository = postRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordView(Long postId) {
        if (postRepository.incrementViewCount(postId) == 0) {
            throw new CommunityApiException(
                HttpStatus.NOT_FOUND, "COMMUNITY_POST_NOT_FOUND", "게시글을 찾을 수 없습니다."
            );
        }
    }
}
