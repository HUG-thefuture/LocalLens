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

    static void index(Context context, Uri uri, Engine engine, Library db, Progress progress)
            throws Exception {
        ContentResolver resolver = context.getContentResolver();
        if (!accepts(uri)) throw new IOException("无法读取此文件");
        boolean previous = db.contains(uri);
        resolver.takePersistableUriPermission(uri, FLAG_GRANT_READ_URI_PERMISSION);
        boolean committed = false;
        try {
            String type = resolver.getType(uri);
            boolean video = type != null && type.startsWith("video/");
            String title = name(resolver, uri, video);
            List<Library.Frame> frames = new ArrayList<>();
            if (video) {
                try (MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
                    retriever.setDataSource(context, uri);
                    String value = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                    long duration = value == null ? 0L : Long.parseLong(value);
                    int count = duration <= 0 ? 1
                            : (int) Math.min(12, Math.max(3, Math.ceil(duration / 10000d)));
                    for (int i = 0; i < count; i++) {
                        if (progress.cancelled()) throw new CancellationException();
                        progress.frame(title, i + 1, count);
                        long time = duration <= 0 ? 0 : (long) ((i + 0.5) * duration / count);
                        Bitmap pixels = frame(retriever, time, Engine.SIZE);
                        if (pixels == null) continue;
                        try {
                            frames.add(new Library.Frame(time, engine.image(pixels)));
                        } finally {
                            pixels.recycle();
                        }
                    }
                }
            } else {
                progress.frame(title, 1, 1);
                frames.add(new Library.Frame(0, encodeImage(context, uri, engine)));
            }
            if (progress.cancelled()) throw new CancellationException();
            db.save(uri, title, video, frames);
            committed = true;
        } finally {
            if (!previous && !committed) db.release(uri);
        }
    }
}
