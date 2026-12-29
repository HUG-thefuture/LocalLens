package app.locallens.search;

import android.app.Activity;
import android.graphics.Bitmap;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static app.locallens.search.Ui.*;

/** Recycled rows and a bounded RAM cache keep previews off disk and the UI thread. */
final class Gallery extends BaseAdapter {
    interface Open {
        void show(Library.Item item);
    }

    private final Activity activity;
    private final Ui ui;
    private final Open open;
    private final List<Library.Item> visible = new ArrayList<>();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return value.getAllocationByteCount();
        }
    };
    private int columns = 2;
    private boolean ranked;
    private volatile int version;

    Gallery(Activity activity, Ui ui, Open open) {
        this.activity = activity;
        this.ui = ui;
        this.open = open;
    }

    void resize(int width) {
        int count = Math.max(2, Math.min(6, width / Math.max(1, ui.dp(158))));
        if (columns == count) return;
        columns = count;
        notifyDataSetChanged();
    }

    int filter(List<Library.Item> entries, int type, boolean ranked) {
        version++;
        this.ranked = ranked;
        visible.clear();
        for (Library.Item entry : entries) {
            if (type == 0 || entry.video == (type == 2)) visible.add(entry);
        }
        notifyDataSetChanged();
        return visible.size();
    }

    void purge() {
        version++;
        cache.evictAll();
    }

    void destroy() {
        loader.shutdownNow();
        purge();
    }

    @Override public int getCount() {
        return (visible.size() + columns - 1) / columns;
    }

    @Override public Object getItem(int position) { return visible.get(position * columns); }
    @Override public long getItemId(int position) { return position; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int position) { return false; }

    @Override public View getView(int position, View convert, ViewGroup parent) {
        LinearLayout row = (LinearLayout) convert;
        if (row == null || row.getChildCount() != columns) {
            row = ui.box(false);
            row.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(12));
            for (int i = 0; i < columns; i++) {
                LinearLayout.LayoutParams p = ui.flex();
                p.setMargins(ui.dp(5), 0, ui.dp(5), 0);
                row.addView(new Tile(), p);
            }
        }
        for (int i = 0; i < columns; i++) {
            int index = position * columns + i;
            Tile tile = (Tile) row.getChildAt(i);
            tile.bind(index < visible.size() ? visible.get(index) : null, index);
        }
        return row;
    }

    static String time(long ms) {
        long s = ms / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60);
    }

    private final class Tile extends LinearLayout {
        private final ImageView image = new ImageView(activity);
        private final TextView title = ui.label("", 13, PINE, false);
        private final TextView video = ui.label("", 12, WHITE, true);
        private final TextView rank = ui.label("", 12, PINE, true);
        private final TextView state = ui.label("", 13, MUTED, false);
        private volatile Library.Item current;

        Tile() {
            super(activity);
            setOrientation(VERTICAL);
            FrameLayout photo = new FrameLayout(activity) {
                @Override protected void onMeasure(int width, int height) {
                    super.onMeasure(width, MeasureSpec.makeMeasureSpec(
                            MeasureSpec.getSize(width) * 4 / 5, MeasureSpec.EXACTLY));
                }
            };
            photo.setBackground(ui.surface(MINT, 17));
            photo.setClipToOutline(true);
            photo.setForeground(ui.touch(0x00000000, 17));
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            photo.addView(image, FILL, FILL);
            state.setGravity(Gravity.CENTER);
            ui.inset(state, 6, 0);
            photo.addView(state, FILL, FILL);
            badge(photo, video, 0xbb143c34, Gravity.BOTTOM | Gravity.END);
            badge(photo, rank, LIME, Gravity.TOP | Gravity.START);
            addView(photo, FILL, WRAP);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            addView(title, ui.params(FILL, WRAP, 2, 6, 2, 0));
            setFocusable(true);
            setOnClickListener(v -> { if (current != null) open.show(current); });
        }

        private void badge(FrameLayout parent, TextView tag, int color, int gravity) {
            ui.inset(tag, 7, 3);
            tag.setBackground(ui.surface(color, 8));
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(WRAP, WRAP, gravity);
            int margin = ui.dp(8);
            p.setMargins(margin, margin, margin, margin);
            parent.addView(tag, p);
        }

        void bind(Library.Item item, int index) {
            current = item;
            setVisibility(item == null ? INVISIBLE : VISIBLE);
            image.setImageDrawable(null);
            if (item == null) return;
            title.setText(item.name);
            rank.setText("#" + (index + 1));
            rank.setVisibility(ranked ? VISIBLE : GONE);
            video.setText("▶  " + time(item.ms));
            video.setVisibility(item.video ? VISIBLE : GONE);
            String key = item.uri + "|" + item.ms;
            Bitmap cached = cache.get(key);
            state.setText(cached == null ? "加载中…" : "");
            if (cached != null) {
                image.setImageBitmap(cached);
                return;
            }
            int requested = version;
            loader.execute(() -> {
                if (requested != version || current != item) return;
                Bitmap preview = null;
                try {
                    preview = Media.thumbnail(activity, item, 400);
                } catch (Exception | OutOfMemoryError ignored) {
                    // Permission might have expired or the user moved the original.
                }
                Bitmap loaded = preview;
                activity.runOnUiThread(() -> {
                    if (requested != version || current != item || activity.isDestroyed()) return;
                    if (loaded != null) cache.put(key, loaded);
                    state.setText(loaded == null ? "无法预览\n请重新添加" : "");
                    image.setImageBitmap(loaded);
                });
            });
        }
    }
}
