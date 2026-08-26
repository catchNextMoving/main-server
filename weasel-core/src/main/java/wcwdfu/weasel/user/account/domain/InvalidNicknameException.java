package wcwdfu.weasel.user.account.domain;

public class InvalidNicknameException extends IllegalArgumentException {

    private final String reason;

    public InvalidNicknameException(String reason, String message) {
        super(message);
        this.reason = reason;
    }

    public String getReason() {
        return reason;
    }
}
