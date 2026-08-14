package wcwdfu.weasel.community.api.response;

import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;

public record CommunityAuthorResponse(String id, String name, String role) {
    public static CommunityAuthorResponse from(UserAccount user) {
        return new CommunityAuthorResponse(
            user.getId().toString(),
            user.getStatus() == UserStatus.DELETED ? "탈퇴한 사용자" : user.getNickname(),
            user.getRole() == UserRole.ADMIN ? "admin" : "member"
        );
    }
}
