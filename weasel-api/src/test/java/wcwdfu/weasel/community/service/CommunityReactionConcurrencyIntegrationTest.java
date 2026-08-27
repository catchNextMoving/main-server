package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.infra.CommunityPostReactionRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

@Tag("medium")
@SpringBootTest
class CommunityReactionConcurrencyIntegrationTest {
    private final CommunityService communityService;
    private final CommunityPostRepository postRepository;
    private final CommunityPostReactionRepository reactionRepository;
    private final UserAccountRepository userRepository;

    @Autowired
    CommunityReactionConcurrencyIntegrationTest(
        CommunityService communityService,
        CommunityPostRepository postRepository,
        CommunityPostReactionRepository reactionRepository,
        UserAccountRepository userRepository
    ) {
        this.communityService = communityService;
        this.postRepository = postRepository;
        this.reactionRepository = reactionRepository;
        this.userRepository = userRepository;
    }

    @Test
    void concurrentSameReactionIsSerializedWithoutDuplicateCount() throws Exception {
        String suffix = UUID.randomUUID().toString();
        UserAccount user = userRepository.saveAndFlush(new UserAccount(
            "community-test-" + suffix,
            "community-test-" + suffix + "@example.com",
            true,
            "cr-" + suffix.substring(0, 12),
            "Community Test",
            null,
            Instant.now()
        ));
        CommunityPost post = postRepository.saveAndFlush(new CommunityPost(
            CommunityCategory.FREE,
            user,
            "title",
            new ObjectMapper().readTree("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"content\"}]}]}"),
            "content",
            1
        ));
        OAuth2User principal = new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")),
            Map.of("sub", user.getGoogleSub()),
            "sub"
        );

        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                Future<?> first = executor.submit(() -> react(principal, post.getId(), ready, start));
                Future<?> second = executor.submit(() -> react(principal, post.getId(), ready, start));
                ready.await();
                start.countDown();
                first.get();
                second.get();
            }

            CommunityPost result = postRepository.findById(post.getId()).orElseThrow();
            assertThat(result.getContentDocument().path("type").asText()).isEqualTo("doc");
            assertThat(result.getContentText()).isEqualTo("content");
            assertThat(result.getContentSchemaVersion()).isEqualTo(1);
            assertThat(result.getLikeCount()).isZero();
            assertThat(result.getDislikeCount()).isZero();
            assertThat(reactionRepository.findAllByPostIdInAndUserId(List.of(post.getId()), user.getId())).isEmpty();
        } finally {
            reactionRepository.deleteAll(
                reactionRepository.findAllByPostIdInAndUserId(List.of(post.getId()), user.getId())
            );
            postRepository.deleteById(post.getId());
            userRepository.deleteById(user.getId());
        }
    }

    private void react(
        OAuth2User principal,
        Long postId,
        CountDownLatch ready,
        CountDownLatch start
    ) {
        try {
            ready.countDown();
            start.await();
            communityService.reactToPost(principal, postId, "like");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }
}
