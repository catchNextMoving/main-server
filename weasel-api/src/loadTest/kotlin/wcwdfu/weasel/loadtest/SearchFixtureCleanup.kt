package wcwdfu.weasel.loadtest

import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.sql.Connection

/** Deletes only fixture-owned search rows after normal API deletion removed their files.  */
object SearchFixtureCleanup {
    private val JSON: JsonMapper = JsonMapper.builder().build()

    @kotlin.Throws(Exception::class)
    fun inspect(db: Connection, manifest: LoadFixture.Manifest, storageRoot: Path): Counts {
        val root = storageRoot.toRealPath()
        var threads = 0
        var messages = 0
        var attachments = 0
        var searches = 0
        var results = 0
        for (account in manifest.accounts!!) {
            val userId = account.userId
            db.prepareStatement("select id,status from chat_thread where user_id=? for update").use { statement ->
                statement.setLong(1, userId)
                statement.executeQuery().use { rows ->
                    while (rows.next()) {
                        check("DELETED" == rows.getString("status")) { "Delete fixture threads through the API before purging." }
                        threads++
                    }
                }
            }
            db.prepareStatement(
                """select m.id,m.user_id from chat_message m join chat_thread t on t.id=m.thread_id
where t.user_id=? for update of m"""
            ).use { statement ->
                statement.setLong(1, userId)
                statement.executeQuery().use { rows ->
                    while (rows.next()) {
                        val author: Long = rows.getLong("user_id")
                        check(!(!rows.wasNull() && author != userId)) { "Cross-account message reference." }
                        messages++
                    }
                }
            }
            db.prepareStatement(
                """select a.storage_provider,a.storage_key,a.metadata_json from chat_attachment a
join chat_message m on m.id=a.message_id join chat_thread t on t.id=m.thread_id
where t.user_id=? for update of a"""
            ).use { statement ->
                statement.setLong(1, userId)
                statement.executeQuery().use { rows ->
                    while (rows.next()) {
                        val provider: String? = rows.getString("storage_provider")
                        requireAbsent(root, userId, provider, rows.getString("storage_key"))
                        val metadata: String? = rows.getString("metadata_json")
                        if (metadata != null) {
                            val variants = JSON.readTree(metadata).path("variants")
                            check(!(!variants.isMissingNode() && !variants.isObject())) { "Invalid variant metadata." }
                            for (variant in variants) {
                                requireAbsent(root, userId, provider, variant.path("storageKey").asString())
                            }
                        }
                        attachments++
                    }
                }
            }
            db.prepareStatement(
                """select r.id,r.status,r.analysis_image_json,t.user_id as owner
from chart_search_request r join chat_thread t on t.id=r.thread_id
where r.user_id=? for update of r"""
            ).use { statement ->
                statement.setLong(1, userId)
                statement.executeQuery().use { rows ->
                    while (rows.next()) {
                        check(rows.getLong("owner") == userId) { "Cross-account search reference." }
                        check(
                            mutableListOf<String>(
                                "SUCCEEDED",
                                "FAILED",
                                "CANCELLED",
                                "NEEDS_INPUT"
                            ).contains(rows.getString("status"))
                        ) { "Active or unknown search state; wait for completion before purging." }
                        val reference: String? = rows.getString("analysis_image_json")
                        if (reference != null) {
                            val image = JSON.readTree(reference)
                            requireAbsent(
                                root,
                                userId,
                                image.path("storageProvider").asString(),
                                image.path("storageKey").asString()
                            )
                        }
                        searches++
                    }
                }
            }
            db.prepareStatement(
                """select s.id from chart_search_result_set s join chart_search_request r on r.id=s.search_request_id
where r.user_id=? for update of s"""
            ).use { statement ->
                statement.setLong(1, userId)
                statement.executeQuery().use { rows -> while (rows.next()) results++ }
            }
        }
        return Counts(threads, messages, attachments, searches, results)
    }

    @kotlin.Throws(Exception::class)
    fun requireAbsent(root: Path, userId: Long, provider: String?, key: String) {
        val pattern = ("(?:chat-attachments|analysis-images)/[0-9]{4}/[0-9]{2}/" + userId
                + "/[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}/(?:display|preview|analysis)\\.jpg")
        check(!(("LOCAL" != provider) || key == null || !key.matches(pattern.toRegex()))) { "Unknown or non-fixture file reference; refusing purge." }
        val target = root.resolve(key).normalize()
        check(target.startsWith(root)) { "File reference escaped storage root." }
        var part = root
        for (segment in root.relativize(target)) {
            part = part.resolve(segment)
            check(!Files.isSymbolicLink(part)) { "Symlink in fixture storage path." }
        }
        check(
            Files.notExists(
                target,
                LinkOption.NOFOLLOW_LINKS
            )
        ) { "Fixture file still exists or cannot be inspected; no DB rows deleted." }
    }

    @kotlin.Throws(Exception::class)
    fun deleteRows(db: Connection, manifest: LoadFixture.Manifest): Counts {
        val statements = arrayOf<String>(
            "delete from chart_search_result_set where search_request_id in (select id from chart_search_request where user_id=?)",
            "delete from chart_search_request where user_id=?",
            "delete from chat_attachment where message_id in (select m.id from chat_message m join chat_thread t on t.id=m.thread_id where t.user_id=?)",
            "delete from chat_message where thread_id in (select id from chat_thread where user_id=?)",
            "delete from chat_thread where user_id=?"
        )
        val counts: MutableList<Int> = ArrayList<Int>()
        for (sql in statements) {
            var count = 0
            for (account in manifest.accounts!!) {
                db.prepareStatement(sql).use { statement ->
                    statement.setLong(1, account.userId)
                    count += statement.executeUpdate()
                }
            }
            counts.add(count)
        }
        return Counts(counts.get(4), counts.get(3), counts.get(2), counts.get(1), counts.get(0))
    }

    @kotlin.jvm.JvmRecord
    data class Counts(val threads: Int, val messages: Int, val attachments: Int, val searches: Int, val results: Int)
}
