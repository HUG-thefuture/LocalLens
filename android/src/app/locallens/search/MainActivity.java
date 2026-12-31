package app.locallens.search;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.database.sqlite.SQLiteFullException;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Toast;

import ai.onnxruntime.OrtException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int PICK = 12;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private Screen screen;
    private Library db;
    private Engine engine;
    private boolean busy;
    private volatile boolean cancelled;
    private List<Library.Item> rows = Collections.emptyList();
    private boolean ranked;
    private String pendingText;
    private Uri pendingImage;
    private final Set<Uri> pendingFiles = new LinkedHashSet<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        db = new Library(getApplicationContext());
        screen = new Screen(this);
        if (state == null) readShare(getIntent());
        run("正在打开本机索引", false, () -> {
            db.releaseUnusedGrants();
            return all("");
        });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        readShare(intent);
        if (!busy) handleShare();
    }

    @SuppressWarnings("deprecation") // The typed Parcelable overload was added in API 33.
    private void readShare(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction())) return;
        setIntent(new Intent());
        pendingText = null;
        pendingImage = null;
        try {
            String type = intent.getType();
            if ("text/plain".equals(type)) {
                CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (text != null) pendingText = text.subSequence(0, Math.min(text.length(), 180)).toString().trim();
            } else if (type != null && type.startsWith("image/")) {
                Uri uri = Build.VERSION.SDK_INT >= 33
                        ? intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                        : intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (Media.accepts(uri)) pendingImage = uri;
            }
        } catch (RuntimeException ignored) {
            toast("无法读取这次分享的内容");
        }
    }

    private void handleShare() {
        if (pendingText != null) {
            String text = pendingText;
            pendingText = null;
            screen.query.setText(text);
            if (!text.isEmpty() && !rows.isEmpty()) search();
        } else if (pendingImage != null) {
            Uri uri = pendingImage;
            pendingImage = null;
            if (rows.isEmpty()) {
                screen.display(rows, false, "请先建立本机索引，再分享一张图片来查找相似画面。");
                return;
            }
            screen.query.setText("");
            screen.allTypes();
            run("查找相似画面", false, () -> new Result(
                    db.search(Media.encodeImage(this, uri, engine())), true,
                    "正在显示与分享图片相似的画面。分享原图不会加入索引。"));
        }
    }

    void pick() {
        if (busy) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"})
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(picker, PICK);
        } catch (android.content.ActivityNotFoundException e) {
            toast("未找到系统文件选择器");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null) return;
        Set<Uri> files = new LinkedHashSet<>();
        ClipData selected = data.getClipData();
        if (selected != null) {
            for (int i = 0; i < selected.getItemCount(); i++) {
                Uri uri = selected.getItemAt(i).getUri();
                if (Media.accepts(uri)) files.add(uri);
            }
        }
        if (Media.accepts(data.getData())) files.add(data.getData());
        if (files.isEmpty()) {
            toast("没有可读取的本机文件");
            return;
        }
        // The activity can be recreated while the system picker is open.
        // The initial database read must finish before starting this import.
        pendingFiles.addAll(files);
        if (!busy) resumePending();
    }

    private void resumePending() {
        if (pendingFiles.isEmpty()) {
            handleShare();
            return;
        }
        Set<Uri> files = new LinkedHashSet<>(pendingFiles);
        pendingFiles.clear();
        screen.allTypes();
        String text = phrase();
        run("正在准备离线识别", true, () -> index(files, text));
    }

    private Result index(Set<Uri> files, String text) throws Exception {
        int added = 0, skipped = 0, reused = 0;
        String reason = "";
        List<Uri> ordered = new ArrayList<>(files);
        try (Media.Batch batch = new Media.Batch(this, ordered.get(0))) {
            for (int i = 0; i < ordered.size(); i++) {
                Uri uri = ordered.get(i);
                Uri following = i + 1 < ordered.size() ? ordered.get(i + 1) : null;
                if (cancelled) break;
                final int done = added + skipped;
                try {
                    batch.index(uri, following, engine(), db, new Media.Progress() {
                        @Override public boolean cancelled() { return cancelled; }
                        @Override public void frame(String name, int frame, int count) {
                            runOnUiThread(() -> {
                                if (!isDestroyed() && !cancelled) {
                                    screen.progress(done, files.size(), name, frame, count);
                                }
                            });
                        }
                    });
                    added++;
                    reused = engine().reused();
                } catch (CancellationException e) {
                    break;
                } catch (SQLiteFullException e) {
                    reason = "剩余空间不足，请清理手机存储后重试。";
                    break;
                } catch (OrtException | LinkageError e) {
                    reason = "模型加载或计算失败，请检查安装包。";
                    break;
                } catch (OutOfMemoryError e) {
                    reason = "可用内存不足，请关闭其他应用后分批添加。";
                    break;
                } catch (Exception e) {
                    skipped++;
                }
            }
        } finally {
            releaseEngine();
        }
        String note = (cancelled ? "已停止，" : "") + "已索引 " + added + " 项";
        if (reused > 0) note += "，复用 " + reused + " 个相同画面的特征";
        if (skipped > 0) note += "，跳过 " + skipped + " 项。请检查格式、文件或读取权限。";
        if (!reason.isEmpty()) note += "  " + reason;
        if (!cancelled && added > 0 && !text.isEmpty() && reason.isEmpty()) {
            try {
                return new Result(db.search(engine().text(text)), true, note);
            } catch (Exception | OutOfMemoryError | LinkageError e) {
                note += "  本次搜索未完成，请重新搜索。";
            }
        }
        return all(note);
    }

    private String phrase() { return screen.query.getText().toString().trim(); }

    void search() {
        if (busy) return;
        String phrase = phrase();
        if (rows.isEmpty()) {
            pick();
        } else if (phrase.isEmpty()) {
            browse();
        } else {
            run("正在匹配画面", false, () -> new Result(
                    db.search(engine().text(phrase)), true, "视频取最相似的采样帧，点开可定位播放。"));
        }
    }

    void browse() {
        if (busy) return;
        screen.allTypes();
        run("正在打开本机索引", false, () -> all(""));
    }

    void stopIndexing() { cancelled = true; }

    private Engine engine() {
        if (engine == null) engine = new Engine(getApplicationContext());
        return engine;
    }

    private void releaseEngine() {
        if (engine != null) engine.release();
        engine = null;
    }

    private static final class Result {
        final List<Library.Item> items;
        final boolean ranked;
        final String note;

        Result(List<Library.Item> items, boolean ranked, String note) {
            this.items = items;
            this.ranked = ranked;
            this.note = note;
        }
    }

    private Result all(String note) { return new Result(db.search(null), false, note); }

    private interface Task {
        Result execute() throws Exception;
    }

    private void run(String title, boolean indexing, Task task) {
        if (busy) return;
        busy = true;
        cancelled = false;
        screen.busy(title, indexing);
        WORKER.execute(() -> {
            try {
                Result result = task.execute();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    rows = result.items;
                    ranked = result.ranked;
                    if (indexing) screen.gallery.purge();
                    busy = false;
                    screen.display(rows, ranked, result.note);
                    resumePending();
                });
            } catch (Exception | LinkageError | OutOfMemoryError e) {
                releaseEngine();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    screen.display(rows, ranked, "未能完成操作，请检查文件、读取权限和剩余空间后重试。");
                    resumePending();
                });
            }
        });
    }

    void privacy() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("本机隐私与索引")
                .setMessage("见图没有联网权限，识别模型已随应用安装。\n\n"
                        + "仅访问你选择的文件。应用私有目录保存文件名、读取地址、帧时间、画面摘要和特征向量，不保存原件副本、缩略图或搜索记录。\n\n"
                        + "点开单项可移除索引。清空索引会释放长期读取权限，不删除原文件。\n\n"
                        + "文件移动或授权到期后请重新添加。系统输入法与文件提供方有各自的隐私设置。")
                .setPositiveButton("知道了", null);
        if (!busy && !rows.isEmpty()) builder.setNeutralButton("清空索引", (d, w) -> confirm(null));
        builder.show();
    }

    void preview(Library.Item item) {
        if (busy) {
            toast("请等待本次操作完成");
            return;
        }
        Preview.show(this, screen.ui, item, () -> confirm(item));
    }

    private void confirm(Library.Item item) {
        boolean all = item == null;
        new AlertDialog.Builder(this)
                .setTitle(all ? "清空本机索引？" : "从索引移除这项？")
                .setMessage((all ? "将移除全部 " + rows.size() + " 项的特征。" : item.name + "\n")
                        + "原文件会保留，之后可重新添加。")
                .setNegativeButton("取消", null)
                .setPositiveButton(all ? "清空" : "移除", (d, w) -> {
                    if (busy) return;
                    screen.gallery.purge();
                    if (all) {
                        screen.query.setText("");
                        screen.allTypes();
                    }
                    run("正在移除索引", false, () -> {
                        if (all) {
                            db.clear();
                            return all("已清空索引，原文件没有改动。");
                        }
                        db.forget(item.uri);
                        List<Library.Item> remaining = new ArrayList<>(rows);
                        remaining.remove(item);
                        return new Result(remaining, ranked, "已移除这项，原文件没有改动。");
                    });
                }).show();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    @Override protected void onStop() {
        super.onStop();
        WORKER.execute(this::releaseEngine);
    }

    @Override protected void onDestroy() {
        cancelled = true;
        screen.gallery.destroy();
        WORKER.execute(() -> {
            releaseEngine();
            db.close();
        });
        super.onDestroy();
    }
}
