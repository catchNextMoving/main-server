package wcwdfu.weasel.user.account.domain;

import java.time.Instant;

public class NicknameChangeCooldownException extends RuntimeException {

    private final Instant availableAt;

    public NicknameChangeCooldownException(Instant availableAt) {
        super("Nickname can be changed after " + availableAt + ".");
        this.availableAt = availableAt;
    }

    public Instant getAvailableAt() {
        return availableAt;
    }
}
