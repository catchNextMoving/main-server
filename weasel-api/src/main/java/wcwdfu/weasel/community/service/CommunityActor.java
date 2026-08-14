package wcwdfu.weasel.community.service;

import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;

public record CommunityActor(UserAccount user) {
    public Long userId() { return user.getId(); }
    public boolean isAdmin() { return user.getRole() == UserRole.ADMIN; }
}
