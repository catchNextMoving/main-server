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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import wcwdfu.weasel.community.api.request.CreateCommunityPostRequest;
import wcwdfu.weasel.community.domain.CommunityPostAttachment;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository;
import wcwdfu.weasel.community.infra.CommunityPostRepository;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.infra.UserAccountRepository;

@Tag("medium")
@SpringBootTest
class CommunityAttachmentConcurrencyIntegrationTest {
    private final CommunityService communityService;
    private final CommunityPostRepository postRepository;
    private final CommunityPostAttachmentRepository attachmentRepository;
    private final UserAccountRepository userRepository;
    private final ObjectMapper objectMapper;

    @Autowired
    CommunityAttachmentConcurrencyIntegrationTest(
        CommunityService communityService,
        CommunityPostRepository postRepository,
        CommunityPostAttachmentRepository attachmentRepository,
        UserAccountRepository userRepository,
        ObjectMapper objectMapper
    ) {
        this.communityService = communityService;
        this.postRepository = postRepository;
        this.attachmentRepository = attachmentRepository;
        this.userRepository = userRepository;
        this.objectMapper = objectMapper;
    }

    @Test
    void sameAttachmentCanBeClaimedByOnlyOneConcurrentPostCreation() throws Exception {
        String suffix = UUID.randomUUID().toString();
        UserAccount user = userRepository.saveAndFlush(new UserAccount(
            "attachment-race-" + suffix,
            "attachment-race-" + suffix + "@example.com",
            true,
            "ar-" + suffix.substring(0, 12),
            "Attachment Race",
            null,
            Instant.now()
        ));
        UUID attachmentId = UUID.randomUUID();
        String titlePrefix = "attachment-race-post-" + suffix + "-";
        attachmentRepository.saveAndFlush(new CommunityPostAttachment(
            attachmentId,
            user,
            "LOCAL",
            "community-attachments/test/" + attachmentId + ".png",
            "test.png",
            "image/png",
            1024L
        ));
        OAuth2User principal = new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")),
            Map.of("sub", user.getGoogleSub()),
            "sub"
        );

        try {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            List<String> results;
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                Future<String> first = executor.submit(() -> createPost(
                    principal, attachmentId, titlePrefix + "first", ready, start
                ));
                Future<String> second = executor.submit(() -> createPost(
                    principal, attachmentId, titlePrefix + "second", ready, start
                ));
                ready.await();
                start.countDown();
                results = List.of(first.get(), second.get());
            }

            assertThat(results).containsExactlyInAnyOrder("CREATED", "COMMUNITY_ATTACHMENT_IN_USE");
            CommunityPostAttachment attached = attachmentRepository.findWithRelationsById(attachmentId).orElseThrow();
            assertThat(attached.getPost()).isNotNull();
            assertThat(postsWithTitlePrefix(titlePrefix)).hasSize(1);
        } finally {
            attachmentRepository.deleteById(attachmentId);
            postRepository.deleteAll(postsWithTitlePrefix(titlePrefix));
            userRepository.deleteById(user.getId());
        }
    }

    private String createPost(
        OAuth2User principal,
        UUID attachmentId,
        String title,
        CountDownLatch ready,
        CountDownLatch start
    ) {
        try {
            ready.countDown();
            start.await();
            communityService.createPost(principal, new CreateCommunityPostRequest(
                "free",
                title,
                objectMapper.readTree("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"content\"}]}]}"),
                1,
                null,
                List.of(attachmentId)
            ));
            return "CREATED";
        } catch (CommunityApiException exception) {
            return exception.getCode();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private List<CommunityPost> postsWithTitlePrefix(String titlePrefix) {
        return postRepository.findAll().stream()
            .filter(post -> post.getTitle() != null && post.getTitle().startsWith(titlePrefix))
            .toList();
    }
}
