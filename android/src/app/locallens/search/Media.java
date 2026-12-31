package app.locallens.search;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;

/** Android codecs handle EXIF orientation and video decoding directly from a content URI. */
final class Media {
    interface Progress {
        boolean cancelled();
        void frame(String name, int current, int total);
    }

    private Media() {}

    static boolean accepts(Uri uri) {
        return uri != null && ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())
                && uri.getAuthority() != null;
    }

    static Bitmap image(Context context, Uri uri, int edge, boolean square) throws IOException {
        if (!accepts(uri)) throw new IOException("仅支持本机文件");
        ImageDecoder.Source source = ImageDecoder.createSource(context.getContentResolver(), uri);
        return ImageDecoder.decodeBitmap(source, (decoder, info, unused) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            int w = info.getSize().getWidth();
            int h = info.getSize().getHeight();
            if (square) decoder.setTargetSize(edge, edge);
            else if (Math.max(w, h) > edge) {
                float ratio = edge / (float) Math.max(w, h);
                decoder.setTargetSize(Math.max(1, Math.round(w * ratio)),
                                      Math.max(1, Math.round(h * ratio)));
            }
        });
    }

    static Bitmap thumbnail(Context context, Library.Item item, int edge) throws IOException {
        if (!item.video) return image(context, item.uri, edge, false);
        try (MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
            retriever.setDataSource(context, item.uri);
            return frame(retriever, item.ms, edge);
        }
    }

    private static Bitmap frame(MediaMetadataRetriever retriever, long ms, int edge) {
        return retriever.getScaledFrameAtTime(ms * 1000,
                MediaMetadataRetriever.OPTION_CLOSEST, edge, edge);
    }

    private static String name(ContentResolver resolver, Uri uri, boolean video) {
        try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                String name = c.getString(0).replace('\n', ' ').replace('\r', ' ').trim();
                if (!name.isEmpty()) return name.substring(0, Math.min(name.length(), 255));
            }
        }
        return video ? "未命名视频" : "未命名图片";
    }

    static float[] encodeImage(Context context, Uri uri, Engine engine) throws Exception {
        Bitmap pixels = image(context, uri, Engine.SIZE, true);
        try {
            return engine.image(pixels);
        } finally {
            pixels.recycle();
        }
    }

    /** One decoder overlaps the next image or sampled frame with current inference.
     * Only the explicitly selected URIs are passed here. Database access and the
     * admission of persistent URI permissions remain on the indexing thread. */
    static final class Batch implements AutoCloseable {
        private final ExecutorService decoder = Executors.newSingleThreadExecutor();
        private final Context context;
        private Future<Bitmap> next;

        Batch(Context context, Uri first) {
            this.context = context;
            next = prepare(first);
        }

        private Future<Bitmap> prepare(Uri uri) {
            if (uri == null) return null;
            return decoder.submit(() -> {
                String type = context.getContentResolver().getType(uri);
                if (type != null && type.startsWith("video/")) return null;
                return image(context, uri, Engine.SIZE, true);
            });
        }

        private Bitmap await(Future<Bitmap> future) throws Exception {
            try { return future.get(); }
            catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof Error) throw (Error) cause;
                if (cause instanceof Exception) throw (Exception) cause;
                throw e;
            }
        }

        // Drain a decoder before closing a retriever it may still be using.
        private void discard(Future<Bitmap> future) {
            if (future == null) return;
            boolean interrupted = false;
            try {
                for (;;) {
                    try {
                        Bitmap pixels = future.get();
                        if (pixels != null) pixels.recycle();
                        return;
                    } catch (InterruptedException e) {
                        interrupted = true;
                    } catch (ExecutionException | CancellationException e) {
                        return;
                    }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }

        @Override public void close() {
            discard(next);
            decoder.shutdown();
        }

        void index(Uri uri, Uri following, Engine engine, Library db, Progress progress)
                throws Exception {
            Bitmap still;
            try { still = await(next); }
            finally { next = prepare(following); }
            try {
                if (progress.cancelled()) throw new CancellationException();
                ContentResolver resolver = context.getContentResolver();
                boolean previous = db.contains(uri);
                resolver.takePersistableUriPermission(uri, FLAG_GRANT_READ_URI_PERMISSION);
                boolean committed = false;
                try {
                    boolean video = still == null;
                    String title = name(resolver, uri, video);
                    List<Library.Frame> frames = new ArrayList<>();
                    if (video) indexVideo(uri, engine, db, progress, title, frames);
                    else {
                        progress.frame(title, 1, 1);
                        engine.indexFrame(still, 0, frames, db);
                    }
                    if (progress.cancelled()) throw new CancellationException();
                    db.save(uri, title, video, frames);
                    committed = true;
                } finally {
                    if (!previous && !committed) db.release(uri);
                }
            } finally {
                if (still != null) still.recycle();
            }
        }

        private void indexVideo(Uri uri, Engine engine, Library db, Progress progress,
                                String title, List<Library.Frame> frames) throws Exception {
            try (MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
                retriever.setDataSource(context, uri);
                String value = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                long duration = value == null ? 0L : Long.parseLong(value);
                long[] times = sampleTimes(duration);
                Future<Bitmap> pending = null;
                try {
                    for (int i = 0; i < times.length; i++) {
                        if (progress.cancelled()) throw new CancellationException();
                        progress.frame(title, i + 1, times.length);
                        Bitmap pixels = pending == null
                                ? frame(retriever, times[i], Engine.SIZE) : await(pending);
                        pending = null;
                        try {
                            if (progress.cancelled()) throw new CancellationException();
                            if (i + 1 < times.length) {
                                long time = times[i + 1];
                                pending = decoder.submit(() -> frame(retriever, time, Engine.SIZE));
                            }
                            if (pixels != null) engine.indexFrame(pixels, times[i], frames, db);
                        } finally {
                            if (pixels != null) pixels.recycle();
                        }
                    }
                } finally { discard(pending); }
            }
        }
    }

    static long[] sampleTimes(long duration) {
        int count = duration <= 0 ? 1 : (int) Math.min(12, Math.max(3, Math.ceil(duration / 10000d)));
        long[] times = new long[count];
        if (duration > 0)
            for (int i = 0; i < count; i++) times[i] = (long) ((i + 0.5) * duration / count);
        return times;
    }
}
