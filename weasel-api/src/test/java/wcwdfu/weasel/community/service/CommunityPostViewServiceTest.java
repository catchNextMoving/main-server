package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import wcwdfu.weasel.community.infra.CommunityPostRepository;

class CommunityPostViewServiceTest {
    private final CommunityPostRepository postRepository = mock(CommunityPostRepository.class);
    private final CommunityPostViewService service = new CommunityPostViewService(postRepository);

    @Test
    void incrementsViewCountWithSingleAtomicUpdate() {
        when(postRepository.incrementViewCount(10L)).thenReturn(1);

        service.recordView(10L);

        verify(postRepository).incrementViewCount(10L);
    }

    @Test
    void missingPostIsRejected() {
        when(postRepository.incrementViewCount(10L)).thenReturn(0);

        assertThatThrownBy(() -> service.recordView(10L))
            .isInstanceOf(CommunityApiException.class)
            .extracting("code")
            .isEqualTo("COMMUNITY_POST_NOT_FOUND");
    }
}
