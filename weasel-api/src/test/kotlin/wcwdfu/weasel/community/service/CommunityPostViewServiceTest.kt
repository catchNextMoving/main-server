package wcwdfu.weasel.community.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.community.infra.CommunityPostRepository

class CommunityPostViewServiceTest {
    private val postRepository: CommunityPostRepository =
        Mockito.mock<CommunityPostRepository>(CommunityPostRepository::class.java)
    private val service = CommunityPostViewService(postRepository)

    @Test
    fun incrementsViewCountWithSingleAtomicUpdate() {
        org.mockito.kotlin.whenever(postRepository.incrementViewCount(10L)).thenReturn(1)

        service.recordView(10L)

        Mockito.verify<CommunityPostRepository>(postRepository).incrementViewCount(10L)
    }

    @Test
    fun missingPostIsRejected() {
        org.mockito.kotlin.whenever(postRepository.incrementViewCount(10L)).thenReturn(0)

        Assertions.assertThatThrownBy(ThrowingCallable { service.recordView(10L) })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_POST_NOT_FOUND")
    }
}
