package wcwdfu.weasel.loadtest;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Deletes only fixture-owned search rows after normal API deletion removed their files. */
final class SearchFixtureCleanup {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    record Counts(int threads, int messages, int attachments, int searches, int results) {}

    static Counts inspect(Connection db, LoadFixture.Manifest manifest, Path storageRoot) throws Exception {
        Path root = storageRoot.toRealPath();
        int threads = 0, messages = 0, attachments = 0, searches = 0, results = 0;
        for (var account : manifest.accounts()) {
            long userId = account.userId();
            try (var statement = db.prepareStatement("select id,status from chat_thread where user_id=? for update")) {
                statement.setLong(1, userId);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        if (!"DELETED".equals(rows.getString("status"))) {
                            throw new IllegalStateException("Delete fixture threads through the API before purging.");
                        }
                        threads++;
                    }
                }
            }
            try (var statement = db.prepareStatement("""
                select m.id,m.user_id from chat_message m join chat_thread t on t.id=m.thread_id
                where t.user_id=? for update of m
                """)) {
                statement.setLong(1, userId);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        long author = rows.getLong("user_id");
                        if (!rows.wasNull() && author != userId) throw new IllegalStateException("Cross-account message reference.");
                        messages++;
                    }
                }
            }
            try (var statement = db.prepareStatement("""
                select a.storage_provider,a.storage_key,a.metadata_json from chat_attachment a
                join chat_message m on m.id=a.message_id join chat_thread t on t.id=m.thread_id
                where t.user_id=? for update of a
                """)) {
                statement.setLong(1, userId);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        String provider = rows.getString("storage_provider");
                        requireAbsent(root, userId, provider, rows.getString("storage_key"));
                        String metadata = rows.getString("metadata_json");
                        if (metadata != null) {
                            JsonNode variants = JSON.readTree(metadata).path("variants");
                            if (!variants.isMissingNode() && !variants.isObject()) throw new IllegalStateException("Invalid variant metadata.");
                            for (JsonNode variant : variants) {
                                requireAbsent(root, userId, provider, variant.path("storageKey").asString());
                            }
                        }
                        attachments++;
                    }
                }
            }
            try (var statement = db.prepareStatement("""
                select r.id,r.status,r.analysis_image_json,t.user_id as owner
                from chart_search_request r join chat_thread t on t.id=r.thread_id
                where r.user_id=? for update of r
                """)) {
                statement.setLong(1, userId);
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        if (rows.getLong("owner") != userId) throw new IllegalStateException("Cross-account search reference.");
                        if (!List.of("SUCCEEDED", "FAILED", "CANCELLED", "NEEDS_INPUT").contains(rows.getString("status"))) {
                            throw new IllegalStateException("Active or unknown search state; wait for completion before purging.");
                        }
                        String reference = rows.getString("analysis_image_json");
                        if (reference != null) {
                            JsonNode image = JSON.readTree(reference);
                            requireAbsent(root, userId, image.path("storageProvider").asString(), image.path("storageKey").asString());
                        }
                        searches++;
                    }
                }
            }
            try (var statement = db.prepareStatement("""
                select s.id from chart_search_result_set s join chart_search_request r on r.id=s.search_request_id
                where r.user_id=? for update of s
                """)) {
                statement.setLong(1, userId);
                try (var rows = statement.executeQuery()) { while (rows.next()) results++; }
            }
        }
        return new Counts(threads, messages, attachments, searches, results);
    }

    static void requireAbsent(Path root, long userId, String provider, String key) throws Exception {
        String pattern = "(?:chat-attachments|analysis-images)/[0-9]{4}/[0-9]{2}/" + userId
            + "/[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}/(?:display|preview|analysis)\\.jpg";
        if (!"LOCAL".equals(provider) || key == null || !key.matches(pattern)) {
            throw new IllegalStateException("Unknown or non-fixture file reference; refusing purge.");
        }
        Path target = root.resolve(key).normalize();
        if (!target.startsWith(root)) throw new IllegalStateException("File reference escaped storage root.");
        Path part = root;
        for (Path segment : root.relativize(target)) {
            part = part.resolve(segment);
            if (Files.isSymbolicLink(part)) throw new IllegalStateException("Symlink in fixture storage path.");
        }
        if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalStateException("Fixture file still exists or cannot be inspected; no DB rows deleted.");
        }
    }

    static Counts deleteRows(Connection db, LoadFixture.Manifest manifest) throws Exception {
        String[] statements = {
            "delete from chart_search_result_set where search_request_id in (select id from chart_search_request where user_id=?)",
            "delete from chart_search_request where user_id=?",
            "delete from chat_attachment where message_id in (select m.id from chat_message m join chat_thread t on t.id=m.thread_id where t.user_id=?)",
            "delete from chat_message where thread_id in (select id from chat_thread where user_id=?)",
            "delete from chat_thread where user_id=?"
        };
        List<Integer> counts = new ArrayList<>();
        for (String sql : statements) {
            int count = 0;
            for (var account : manifest.accounts()) {
                try (var statement = db.prepareStatement(sql)) {
                    statement.setLong(1, account.userId());
                    count += statement.executeUpdate();
                }
            }
            counts.add(count);
        }
        return new Counts(counts.get(4), counts.get(3), counts.get(2), counts.get(1), counts.get(0));
    }
}
