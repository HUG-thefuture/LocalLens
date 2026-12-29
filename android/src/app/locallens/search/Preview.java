package app.locallens.search;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.media.MediaPlayer;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import static app.locallens.search.Ui.*;

final class Preview {
    private static final String UNAVAILABLE = "原文件不可用，请重新添加\n或检查系统是否支持此格式";
    private Preview() {}

    static void show(MainActivity host, Ui ui, Library.Item item, Runnable forget) {
        Dialog dialog = new Dialog(host, android.R.style.Theme_Material_NoActionBar);
        Window window = dialog.getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout page = ui.box(true);
        page.setBackgroundColor(0xff0a211d);
        Screen.applyInsets(window, page);
        LinearLayout bar = ui.box(false);
        ui.inset(bar, 14, 10);
        bar.addView(ui.button("关闭", WHITE, PINE, v -> dialog.dismiss()));
        TextView description = ui.label(item.video ? "定位到 " + Gallery.time(item.ms) : "图片预览",
                15, MINT, false);
        description.setGravity(Gravity.CENTER);
        bar.addView(description, ui.flex());
        bar.addView(ui.button("移除索引", WHITE, PINE, v -> {
            dialog.dismiss();
            forget.run();
        }));
        page.addView(bar, FILL, WRAP);
        FrameLayout content = new FrameLayout(host);
        page.addView(content, new LinearLayout.LayoutParams(FILL, 0, 1));
        TextView status = ui.label("正在读取原文件…", 15, MINT, false);
        status.setGravity(Gravity.CENTER);
        content.addView(status, FILL, FILL);
        TextView name = ui.label(item.name, 14, WHITE, false);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(3);
        ui.inset(name, 16, 18);
        page.addView(name, FILL, WRAP);
        dialog.setContentView(page);
        dialog.show();
        window.setLayout(FILL, FILL);
        if (item.video) {
            VideoView player = new VideoView(host);
            content.addView(player, new FrameLayout.LayoutParams(FILL, FILL, Gravity.CENTER));
            MediaController controller = new MediaController(host);
            player.setMediaController(controller);
            player.setOnPreparedListener(media -> {
                if (!dialog.isShowing()) return;
                status.setText("");
                media.seekTo(item.ms, MediaPlayer.SEEK_CLOSEST);
                player.start();
            });
            player.setOnErrorListener((media, what, extra) -> {
                player.setVisibility(VideoView.GONE);
                status.setText(UNAVAILABLE);
                return true;
            });
            dialog.setOnDismissListener(d -> {
                controller.hide();
                player.stopPlayback();
            });
            player.setVideoURI(item.uri);
        } else {
            ImageView preview = new ImageView(host);
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            content.addView(preview, FILL, FILL);
            new Thread(() -> {
                try {
                    Bitmap image = Media.image(host, item.uri, 2048, false);
                    host.runOnUiThread(() -> {
                        if (dialog.isShowing() && !host.isDestroyed()) {
                            status.setText("");
                            preview.setImageBitmap(image);
                        } else {
                            image.recycle();
                        }
                    });
                } catch (Exception | OutOfMemoryError e) {
                    host.runOnUiThread(() -> status.setText(UNAVAILABLE));
                }
            }, "preview").start();
        }
    }
}
