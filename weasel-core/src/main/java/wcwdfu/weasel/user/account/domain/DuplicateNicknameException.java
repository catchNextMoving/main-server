package wcwdfu.weasel.user.account.domain;

public class DuplicateNicknameException extends RuntimeException {

    public DuplicateNicknameException() {
        super("Nickname is already in use.");
    }
}
