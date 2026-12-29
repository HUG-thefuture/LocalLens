package app.locallens.search;

import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;

import static app.locallens.search.Ui.*;

/** Fixed search controls above a scrollable library, including on small landscape screens. */
final class Screen {
    private final MainActivity host;
    final Ui ui;
    final Gallery gallery;
    final EditText query;
    private final ListView list;
    private final TextView add, clear, caption, report, stage, detail, stop, nothing;
    private final ImageButton find;
    private final ProgressBar progress;
    private final LinearLayout status, filters, intro;
    private final TextView[] tabs = new TextView[3];
    private int filter;
    private boolean ranked;
    private List<Library.Item> rows = Collections.emptyList();

    Screen(MainActivity host) {
        this.host = host;
        ui = new Ui(host);
        LinearLayout page = ui.box(true);
        page.setBackgroundColor(PAPER);
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        applyInsets(host.getWindow(), page);

        LinearLayout toolbar = ui.box(false);
        ui.inset(toolbar, 17, 10);
        ImageView icon = new ImageView(host);
        icon.setImageResource(R.drawable.mark);
        icon.setBackground(ui.surface(PINE, 13));
        toolbar.addView(icon, ui.params(ui.dp(40), ui.dp(40), 0, 0, 9, 0));
        toolbar.addView(ui.label("见图", 22, PINE, true), ui.flex());
        TextView privacy = ui.button("仅本机", PINE, MINT, v -> host.privacy());
        privacy.setCompoundDrawablesWithIntrinsicBounds(R.drawable.shield, 0, 0, 0);
        privacy.setCompoundDrawablePadding(ui.dp(4));
        privacy.setContentDescription("查看本机隐私与索引管理");
        toolbar.addView(privacy);
        add = ui.button("＋ 添加", WHITE, PINE, v -> host.pick());
        toolbar.addView(add, ui.params(WRAP, WRAP, 8, 0, 0, 0));
        page.addView(toolbar, FILL, WRAP);

        LinearLayout field = ui.box(false);
        GradientDrawable surface = ui.surface(WHITE, 21);
        surface.setStroke(ui.dp(1), 0xffd7e5dd);
        field.setBackground(surface);
        field.setPadding(ui.dp(15), ui.dp(5), ui.dp(5), ui.dp(5));
        query = new EditText(host);
        query.setHint("描述画面，如海边的日落");
        query.setTextSize(16);
        query.setTextColor(PINE);
        query.setHintTextColor(MUTED);
        query.setBackground(null);
        query.setSingleLine();
        query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        query.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setFilters(new InputFilter[]{new InputFilter.LengthFilter(180)});
        query.setOnEditorActionListener((v, action, key) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || key != null
                    && key.getKeyCode() == KeyEvent.KEYCODE_ENTER && key.getAction() == KeyEvent.ACTION_DOWN) {
                host.search();
                return true;
            }
            return false;
        });
        field.addView(query, ui.flex());
        clear = ui.button("×", MUTED, WHITE, v -> {
            query.setText("");
            host.browse();
        });
        clear.setTextSize(21);
        clear.setContentDescription("清除搜索并显示全部");
        field.addView(clear, ui.dp(44), WRAP);
        find = new ImageButton(host);
        find.setContentDescription("搜索");
        find.setImageResource(R.drawable.search);
        find.setBackground(ui.touch(PINE, 16));
        find.setOnClickListener(v -> host.search());
        field.addView(find, ui.dp(48), ui.dp(48));
        page.addView(field, ui.params(FILL, WRAP, 17, 3, 17, 6));

        list = new ListView(host);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setItemsCanFocus(true);
        LinearLayout content = ui.box(true);
        content.setPadding(ui.dp(17), ui.dp(7), ui.dp(17), 0);
        status = ui.box(true);
        status.setBackground(ui.surface(MINT, 19));
        ui.inset(status, 15, 12);
        LinearLayout heading = ui.box(false);
        stage = ui.label("", 16, PINE, true);
        stage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        heading.addView(stage, ui.flex());
        stop = ui.button("停止", PINE, WHITE, v -> {
            host.stopIndexing();
            v.setEnabled(false);
            ((TextView) v).setText("停止中");
        });
        heading.addView(stop);
        status.addView(heading, FILL, WRAP);
        progress = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        status.addView(progress, ui.params(FILL, ui.dp(10), 0, 6, 0, 6));
        detail = ui.label("", 13, MUTED, false);
        detail.setSingleLine();
        detail.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        status.addView(detail, FILL, WRAP);
        content.addView(status, ui.params(FILL, WRAP, 0, 4, 0, 10));
        report = ui.label("", 14, MUTED, false);
        report.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(report, ui.params(FILL, WRAP, 2, 3, 2, 10));

        intro = welcome();
        content.addView(intro, ui.params(FILL, WRAP, 0, 6, 0, 18));
        filters = ui.box(false);
        String[] types = {"全部", "图片", "视频"};
        for (int i = 0; i < types.length; i++) {
            final int type = i;
            tabs[i] = ui.button(types[i], PINE, MINT, v -> {
                filter = type;
                updateGallery();
            });
            filters.addView(tabs[i], ui.params(WRAP, WRAP, 0, 0, 5, 0));
        }
        TextView manage = ui.button("管理", MUTED, PAPER, v -> host.privacy());
        manage.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        ui.inset(manage, 4, 4);
        filters.addView(manage, ui.flex());
        content.addView(filters, ui.params(FILL, WRAP, 0, 0, 0, 12));
        caption = ui.label("", 14, MUTED, false);
        content.addView(caption, ui.params(FILL, WRAP, 2, 0, 2, 12));
        nothing = ui.label("", 15, MUTED, false);
        nothing.setGravity(Gravity.CENTER);
        content.addView(nothing, ui.params(FILL, WRAP, 0, 34, 0, 28));
        list.addHeaderView(content, null, false);
        gallery = new Gallery(host, ui, host::preview);
        list.setAdapter(gallery);
        list.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            if (r - l != oldR - oldL) list.post(() -> gallery.resize(list.getWidth()));
        });
        page.addView(list, new LinearLayout.LayoutParams(FILL, 0, 1));
        host.setContentView(page);
        display(rows, false, "");
    }

    @SuppressWarnings("deprecation") // Android 15 enforces edge-to-edge for this target SDK.
    static void applyInsets(Window window, View page) {
        if (Build.VERSION.SDK_INT >= 30) {
            if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false);
            page.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() |
                        WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        }
    }

    private LinearLayout welcome() {
        LinearLayout card = ui.box(true);
        card.setBackground(ui.surface(MINT, 26));
        ui.inset(card, 18, 26);
        ImageView scene = new ImageView(host);
        scene.setImageResource(R.drawable.scene);
        card.addView(scene, FILL, ui.dp(130));
        TextView title = ui.label("凭印象，找到那一张", 23, PINE, true);
        title.setGravity(Gravity.CENTER);
        card.addView(title, ui.params(FILL, WRAP, 0, 16, 0, 9));
        TextView body = ui.label("选好图片和视频，见图会在手机上识别画面。\n以后输入一句描述，就能搜索。", 14, MUTED, false);
        body.setGravity(Gravity.CENTER);
        body.setLineSpacing(ui.dp(4), 1);
        card.addView(body, FILL, WRAP);
        TextView choose = ui.button("选择图片和视频", PINE, LIME, v -> host.pick());
        choose.setTextSize(16);
        choose.setMinHeight(ui.dp(52));
        card.addView(choose, ui.params(FILL, WRAP, 9, 23, 9, 13));
        card.addView(ui.label("无需登录  ·  离线识别  ·  原件留在原处", 12, MUTED, false));
        return card;
    }

    void busy(String text, boolean canStop) {
        InputMethodManager keyboard = host.getSystemService(InputMethodManager.class);
        keyboard.hideSoftInputFromWindow(query.getWindowToken(), 0);
        query.clearFocus();
        controls(false);
        report.setVisibility(View.GONE);
        intro.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        stop.setVisibility(canStop ? View.VISIBLE : View.GONE);
        stop.setEnabled(true);
        stop.setText("停止");
        stage.setText(text);
        detail.setText(canStop ? "只读取所选文件，请保持应用打开" : "所有操作都在本机完成");
        progress.setIndeterminate(true);
        list.setSelection(0);
    }

    void progress(int done, int count, String name, int frame, int total) {
        stage.setText("本机识别  " + (done + 1) + " / " + count);
        detail.setText(name + (total > 1 ? "  ·  第 " + frame + " / " + total + " 帧" : ""));
        progress.setIndeterminate(false);
        progress.setMax(count * 100);
        progress.setProgress(done * 100 + (frame - 1) * 100 / total);
    }

    private void controls(boolean enabled) {
        for (View v : new View[]{add, clear, find, query}) {
            v.setEnabled(enabled);
            v.setAlpha(enabled ? 1f : 0.55f);
        }
    }

    void display(List<Library.Item> rows, boolean ranked, String note) {
        this.rows = rows;
        this.ranked = ranked;
        controls(true);
        report.setText(note);
        report.setVisibility(note.isEmpty() ? View.GONE : View.VISIBLE);
        status.setVisibility(View.GONE);
        intro.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        filters.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
        caption.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
        updateGallery();
        list.setSelection(0);
    }

    private void updateGallery() {
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setBackground(ui.touch(i == filter ? PINE : MINT, 16));
            tabs[i].setTextColor(i == filter ? WHITE : PINE);
            tabs[i].setSelected(i == filter);
        }
        int count = gallery.filter(rows, filter, ranked);
        caption.setText((ranked ? "按画面相似度排列" : "本机索引") + "  ·  " + count + " 项");
        nothing.setVisibility(count == 0 && !rows.isEmpty() ? View.VISIBLE : View.GONE);
        nothing.setText("还没有添加" + (filter == 1 ? "图片" : "视频"));
    }

    void allTypes() { filter = 0; }
}
