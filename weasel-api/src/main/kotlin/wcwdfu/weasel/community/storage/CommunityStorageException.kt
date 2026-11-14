package wcwdfu.weasel.community.storage

class CommunityStorageException : RuntimeException {
    constructor(message: String?, cause: Throwable?) : super(message, cause)

    constructor(message: String?) : super(message)
}
