package local.yyy.accounts;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

@Service
final class GenerationDeletion {
    private final JdbcTemplate db;
    private final ObjectStorage storage;
    private final TransactionTemplate tx;

    GenerationDeletion(JdbcTemplate db, ObjectStorage storage, PlatformTransactionManager manager) {
        this.db = db;
        this.storage = storage;
        tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    record Pending(String uploadId, String status, int attempts, String errorCode) {}

    List<Pending> list(long owner) {
        return db.query("SELECT upload_id,status,attempts,error_code FROM generation_deletions WHERE owner_user_id=? ORDER BY created_at", (rs,n) -> new Pending(rs.getString(1),rs.getString(2),rs.getInt(3),rs.getString(4)), owner);
    }

    boolean delete(long owner, String upload) {
        tx.executeWithoutResult(ignored -> {
            var keys = db.queryForList("SELECT object_key FROM uploads WHERE id=? AND owner_user_id=? AND storage_state='READY' FOR UPDATE", String.class, upload, owner);
            if (keys.isEmpty()) {
                if (db.queryForList("SELECT upload_id FROM generation_deletions WHERE upload_id=? AND owner_user_id=?", String.class, upload, owner).isEmpty()) throw new GenerationService.NotFound();
                return;
            }
            // This transaction is the deletion fence. No version can be inserted after the upload row is gone.
            db.update("INSERT INTO generation_deletions(upload_id,owner_user_id,object_key,status) VALUES (?,?,?,'DELETING')", upload, owner, keys.getFirst());
            db.update("DELETE FROM generation_jobs WHERE upload_id=? AND owner_user_id=?", upload, owner);
            db.update("DELETE FROM uploads WHERE id=? AND owner_user_id=?", upload, owner);
        });
        return cleanup(owner, upload);
    }

    boolean cleanup(long owner, String upload) {
        return Boolean.TRUE.equals(tx.execute(ignored -> {
            var keys = db.queryForList("SELECT object_key FROM generation_deletions WHERE upload_id=? AND owner_user_id=? FOR UPDATE", String.class, upload, owner);
            if (keys.isEmpty()) return true;
            try {
                storage.remove(keys.getFirst());
            } catch (Exception failure) {
                db.update("UPDATE generation_deletions SET status='CLEANUP_REQUIRED',attempts=attempts+1,error_code='STORAGE_DELETE_FAILED' WHERE upload_id=? AND owner_user_id=?", upload, owner);
                return false;
            }
            db.update("DELETE FROM generation_deletions WHERE upload_id=? AND owner_user_id=?", upload, owner);
            return true;
        }));
    }

    @EventListener(ApplicationReadyEvent.class)
    void recover() {
        record Entry(long owner, String upload) {}
        for (var entry : db.query("SELECT owner_user_id,upload_id FROM generation_deletions", (rs,n) -> new Entry(rs.getLong(1),rs.getString(2)))) {
            try { cleanup(entry.owner(), entry.upload()); }
            catch (org.springframework.dao.DataAccessException failure) {
                org.slf4j.LoggerFactory.getLogger(GenerationDeletion.class).warn("Deletion cleanup deferred: {}", failure.getClass().getSimpleName());
            }
        }
    }
}
