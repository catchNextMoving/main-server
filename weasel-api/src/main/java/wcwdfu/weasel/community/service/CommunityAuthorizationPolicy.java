package wcwdfu.weasel.community.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Component
public class CommunityAuthorizationPolicy {

    public void requireCanCreatePost(CommunityActor actor, CommunityCategory category) {
        if (category == CommunityCategory.NOTICES && !actor.isAdmin()) {
            forbidden("운영자의 글은 관리자만 작성할 수 있습니다.");
        }
    }

    public void requireCanManage(CommunityActor actor, UserAccount author) {
        if (!actor.isAdmin() && !actor.userId().equals(author.getId())) {
            forbidden("본인이 작성한 항목만 수정하거나 삭제할 수 있습니다.");
        }
    }

    public void requireAdmin(CommunityActor actor) {
        if (!actor.isAdmin()) forbidden("관리자 권한이 필요합니다.");
    }

    public void requireCanPin(CommunityActor actor, CommunityCategory category) {
        requireAdmin(actor);
        if (category != CommunityCategory.NOTICES) {
            throw new CommunityApiException(
                HttpStatus.CONFLICT,
                "COMMUNITY_PIN_NOT_ALLOWED",
                "운영자의 글만 고정할 수 있습니다."
            );
        }
    }

    private void forbidden(String message) {
        throw new CommunityApiException(HttpStatus.FORBIDDEN, "COMMUNITY_FORBIDDEN", message);
    }
}
