package wcwdfu.weasel.community.storage;

public class CommunityStorageException extends RuntimeException {
    public CommunityStorageException(String message, Throwable cause) {
        super(message, cause);
    }

    public CommunityStorageException(String message) {
        super(message);
    }
}
