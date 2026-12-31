package app.locallens.search;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.UriPermission;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;

/** The database never contains original images, thumbnails, audio, or search terms. */
final class Library extends SQLiteOpenHelper {
    static final class Frame {
        final long ms;
        final float[] embedding;
        final String key;
        Frame(long ms, float[] embedding) { this(ms, embedding, null); }
        Frame(long ms, float[] embedding, String key) {
            this.key = key;
            this.ms = ms;
            this.embedding = embedding;
        }
    }

    static final class Item {
        final Uri uri;
        final String name;
        final boolean video;
        final long ms;
        final float score;
        Item(Uri uri, String name, boolean video, long ms, float score) {
            this.uri = uri;
            this.name = name;
            this.video = video;
            this.ms = ms;
            this.score = score;
        }
    }

    private final ContentResolver resolver;

    Library(Context context) {
        super(context, new File(context.getNoBackupFilesDir(), "library.db").getPath(), null, 2);
        resolver = context.getContentResolver();
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE media(id INTEGER PRIMARY KEY, uri TEXT UNIQUE NOT NULL, "
                + "name TEXT NOT NULL, video INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE frames(media_id INTEGER NOT NULL REFERENCES media(id) ON DELETE CASCADE, "
                + "ms INTEGER NOT NULL, embedding BLOB NOT NULL)");
        db.execSQL("CREATE INDEX by_media ON frames(media_id, ms)");
        addPixelKeys(db);
    }

    private static void addPixelKeys(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE frames ADD COLUMN pixel_key TEXT");
        db.execSQL("CREATE INDEX by_pixels ON frames(pixel_key) WHERE pixel_key IS NOT NULL");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        // Existing rows are still searchable. They acquire a key on explicit re-import.
        if (from == 1 && to == 2) addPixelKeys(db);
        else throw new IllegalStateException("未支持的索引版本");
    }

    float[] findEmbedding(String key) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT embedding FROM frames WHERE pixel_key = ? LIMIT 1", new String[]{key})) {
            return c.moveToFirst() ? Vectors.unpack(c.getBlob(0)) : null;
        }
    }

    // Re-importing the same URI atomically updates it. A failed video never leaves partial rows.
    void save(Uri uri, String name, boolean video, List<Frame> frames) {
        if (frames.isEmpty()) throw new IllegalArgumentException("没有可用画面");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("media", "uri = ?", new String[]{uri.toString()});
            ContentValues values = new ContentValues();
            values.put("uri", uri.toString());
            values.put("name", name);
            values.put("video", video);
            long id = db.insertOrThrow("media", null, values);
            for (Frame frame : frames) {
                values.clear();
                values.put("media_id", id);
                values.put("ms", frame.ms);
                values.put("embedding", Vectors.pack(frame.embedding));
                values.put("pixel_key", frame.key);
                db.insertOrThrow("frames", null, values);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    List<Item> search(float[] query) {
        List<Item> rows = new ArrayList<>();
        String sql = query == null
                ? "SELECT id,uri,name,video,MIN(ms) FROM media m JOIN frames f ON m.id = f.media_id "
                    + "GROUP BY m.id ORDER BY m.id DESC"
                : "SELECT id,uri,name,video,ms,embedding FROM media m JOIN frames f ON m.id = f.media_id "
                    + "ORDER BY m.id DESC, ms ASC";
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            long previous = -1;
            while (c.moveToNext()) {
                long id = c.getLong(0);
                float score = query == null ? 0f : Vectors.similarity(c.getBlob(5), query);
                if (previous == id) {
                    if (score <= rows.get(rows.size() - 1).score) continue;
                    rows.remove(rows.size() - 1);
                }
                previous = id;
                rows.add(new Item(Uri.parse(c.getString(1)), c.getString(2),
                        c.getInt(3) != 0, c.getLong(4), score));
            }
        }
        if (query != null) rows.sort((a, b) -> Float.compare(b.score, a.score));
        return rows;
    }

    boolean contains(Uri uri) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM media WHERE uri = ?",
                new String[]{uri.toString()})) {
            return c.moveToFirst();
        }
    }

    void forget(Uri uri) {
        getWritableDatabase().delete("media", "uri = ?", new String[]{uri.toString()});
        release(uri);
    }

    void clear() {
        getWritableDatabase().delete("media", null, null);
        releaseUnusedGrants();
    }

    // If Android stops this process between granting access and committing a row,
    // release the leftover permission on next launch.
    void releaseUnusedGrants() {
        Set<String> keep = new HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT uri FROM media", null)) {
            while (c.moveToNext()) keep.add(c.getString(0));
        }
        for (UriPermission grant : resolver.getPersistedUriPermissions()) {
            if (!keep.contains(grant.getUri().toString())) release(grant.getUri());
        }
    }

    void release(Uri uri) {
        try {
            resolver.releasePersistableUriPermission(uri, FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // The documents provider can revoke a grant if the file is removed.
        }
    }
}
