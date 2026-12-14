package org.telegram.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.telepremium.TPStrings;
import org.telegram.messenger.telepremium.ai.TPAiClient;
import org.telegram.messenger.telepremium.ai.TPAiStore;
import org.telegram.messenger.telepremium.ai.TPOmni;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import kotlinx.coroutines.Job;

/** Standalone, account-local AI chat. No access to Telegram messages or Vault APIs. */
public final class PolygonAiChatActivity extends BaseFragment {
    private static final String KEY = "polygon_chat_v1_";
    private static final int PICK = 1961, EXPORT = 1962, EXPORT_IMAGE = 1963, CAMERA = 1964, CAMERA_PERMISSION = 1965;
    private static final int MAX_THREADS = 40, MAX_TURNS = 160, MAX_TEXT = 32000;
    private static final long MAX_FILE = 8_000_000L;
    private final String initialDraft;
    private final ArrayList<Turn> turns = new ArrayList<>();
    private Context host;
    private long owner;
    private long revision;
    private String id = "", connectionId = "", modelId = "", lastRoute = "";
    private boolean imageMode, closed, browsing, importing;
    private int visibleTurns = 30;
    private Job request;
    private Turn running;
    private LinearLayout stack;
    private ScrollView scroll;
    private TextView modelBar, send, mode, attachment, status, liveText, jump;
    private File cameraFile;
    private Uri cameraUri;
    private boolean insertingSuggestion;
    private EditText input;
    private JSONObject attached;
    private String exportPending;
    private File imageExportPending;

    private static final class Turn {
        String role, text, label, kind, file, error, attachments;
        Turn(String role, String text, String label) {
            this.role = role; this.text = text; this.label = label;
            kind = ""; file = ""; error = ""; attachments = "[]";
        }
        JSONObject encode() throws Exception {
            return new JSONObject().put("role", role).put("text", text).put("label", label)
                    .put("kind", kind).put("file", file).put("error", error).put("attachments", attachments);
        }
        static Turn decode(JSONObject o) {
            Turn t = new Turn(o.optString("role"), o.optString("text"), o.optString("label"));
            t.kind = o.optString("kind"); t.file = o.optString("file"); t.error = o.optString("error");
            t.attachments = o.optString("attachments", "[]");
            return t;
        }
    }

    public PolygonAiChatActivity() { this(""); }
    public PolygonAiChatActivity(String initialDraft) { this.initialDraft = initialDraft == null ? "" : initialDraft; }
    public static String title() { return tr("AI-чат", "AI Chat"); }
    public static String description() { return tr("Модели, изображения и тексты", "Models, images and writing"); }
    private static String tr(String ru, String en) { return TPStrings.isRussian() ? ru : en; }
    private static int dp(float n) { return AndroidUtilities.dp(n); }
    @Override public Theme.ResourcesProvider getResourceProvider() { return PolygonDesign.PROVIDER; }

    @Override
    public View createView(Context context) {
        host = context;
        owner = getUserConfig().getClientUserId();
        actionBar.setTitle(title());
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new org.telegram.ui.ActionBar.ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int item) {
                if (item == -1) finishFragment();
                if (item == 1) historyDialog();
                if (item == 2) more();
            }
        });
        actionBar.createMenu().addItem(1, R.drawable.tp_ic_chat)
                .setContentDescription(tr("История и новый чат", "History and new chat"));
        actionBar.createMenu().addItem(2, R.drawable.ic_ab_other)
                .setContentDescription(tr("Действия с чатом", "Chat actions"));

        LinearLayout root = column();
        root.setBackgroundColor(PolygonDesign.BASE);
        root.setPadding(dp(12), dp(8), dp(12), dp(8));
        root.setFocusableInTouchMode(true);
        root.requestFocus();

        modelBar = chip("", this::routeSheet);
        modelBar.setSingleLine(true);
        modelBar.setEllipsize(android.text.TextUtils.TruncateAt.END);
        modelBar.setContentDescription(tr("Выбрать модель и подключение", "Select model and connection"));
        LinearLayout.LayoutParams selector = new LinearLayout.LayoutParams(-2, dp(40));
        selector.gravity = Gravity.CENTER_HORIZONTAL;
        selector.bottomMargin = dp(8);
        root.addView(modelBar, selector);

        status = text("", 13, PolygonDesign.SECONDARY);
        status.setPadding(dp(8), dp(5), dp(8), dp(5));
        status.setVisibility(View.GONE);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        android.widget.FrameLayout transcript = new android.widget.FrameLayout(host);
        scroll = new ScrollView(host);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        stack = column();
        stack.setPadding(dp(4), dp(8), dp(4), dp(12));
        scroll.addView(stack, new ScrollView.LayoutParams(-1, -2));
        transcript.addView(scroll, new android.widget.FrameLayout.LayoutParams(-1, -1));
        jump = icon("↓", tr("К последнему сообщению", "Jump to latest"), false, this::scrollBottom);
        android.widget.FrameLayout.LayoutParams jp = new android.widget.FrameLayout.LayoutParams(dp(42), dp(42), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        jp.bottomMargin = dp(10);
        transcript.addView(jump, jp);
        jump.setVisibility(View.GONE);
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) ->
                jump.setVisibility(turns.isEmpty() || nearBottom() ? View.GONE : View.VISIBLE));
        root.addView(transcript, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout composer = column();
        composer.setPadding(dp(4), dp(4), dp(4), dp(4));
        composer.setBackground(PolygonDesign.panel(PolygonDesign.SURFACE, 25, PolygonDesign.LINE));
        attachment = chip("", this::dropAttachment);
        attachment.setVisibility(View.GONE);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, dp(40));
        ap.setMargins(dp(8), dp(4), dp(8), 0);
        composer.addView(attachment, ap);

        mode = chip("", this::toggleImageMode);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, dp(32));
        mp.setMargins(dp(8), dp(5), dp(8), 0);
        composer.addView(mode, mp);

        LinearLayout line = new LinearLayout(host);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(48));
        TextView plus = icon("+", tr("Вложения и действия", "Attachments and actions"), false, this::composerMenu);
        line.addView(plus, new LinearLayout.LayoutParams(dp(44), dp(44)));
        input = new EditText(host);
        input.setTextColor(PolygonDesign.PRIMARY);
        input.setHintTextColor(PolygonDesign.SECONDARY);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setTextSize(16);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setIncludeFontPadding(false);
        input.setMinHeight(dp(48));
        input.setPadding(dp(10), dp(10), dp(10), dp(10));
        input.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        input.setMaxLines(6);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MAX_TEXT)});
        line.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        send = icon("↑", tr("Отправить", "Send"), true, this::sendOrStop);
        line.addView(send, new LinearLayout.LayoutParams(dp(44), dp(44)));
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderSend(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        composer.addView(line, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams composerLayout = new LinearLayout.LayoutParams(-1, -2);
        composerLayout.setMargins(dp(4), 0, dp(4), 0);
        root.addView(composer, composerLayout);

        if (!initialDraft.isEmpty()) {
            startEmpty();
            input.setText(initialDraft);
            input.setSelection(input.length());
            notice(tr("Черновик из анализера. Отправка только по твоему нажатию.",
                    "Draft from Analyzer. Nothing is sent until you press Send."));
        } else {
            String last = TPAiStore.getPrivate(prefix() + "last");
            if (last.isEmpty() || !load(last)) startEmpty();
        }
        renderControls();
        renderTurns();
        fragmentView = root;
        return root;
    }

    private String prefix() { return KEY + owner + "_"; }
    private boolean alive() { return !closed && getUserConfig().getClientUserId() == owner && owner > 0; }
    private TPAiStore.Connection currentConnection() { return TPAiStore.get(connectionId); }
    private void startEmpty() {
        id = UUID.randomUUID().toString();
        turns.clear();
        visibleTurns = 30;
        lastRoute = "";
        TPAiStore.Connection c = TPAiStore.getDefault();
        connectionId = c == null ? "" : c.id;
        modelId = c == null || c.model == null ? "" : c.model;
        imageMode = false;
    }

    private boolean load(String key) {
        try {
            JSONObject data = new JSONObject(TPAiStore.getPrivate(prefix() + "thread_" + key));
            id = key;
            connectionId = data.optString("connection");
            modelId = data.optString("model");
            lastRoute = data.optString("lastRoute");
            imageMode = data.optBoolean("image");
            turns.clear();
            visibleTurns = 30;
            JSONArray list = data.optJSONArray("turns");
            for (int i = 0; list != null && i < list.length(); i++) {
                JSONObject o = list.optJSONObject(i);
                if (o != null) turns.add(Turn.decode(o));
            }
            return true;
        } catch (Exception e) { return false; }
    }

    private JSONArray history() {
        try { return new JSONArray(TPAiStore.getPrivate(prefix() + "history")); }
        catch (Exception e) { return new JSONArray(); }
    }

    private boolean roomForThread() {
        JSONArray h = history();
        for (int i = 0; i < h.length(); i++)
            if (h.optJSONObject(i) != null && id.equals(h.optJSONObject(i).optString("id"))) return true;
        return h.length() < MAX_THREADS;
    }

    private void save() {
        if (!alive() || turns.isEmpty()) return;
        try {
            JSONArray a = new JSONArray();
            for (Turn turn : turns) a.put(turn.encode());
            JSONObject data = new JSONObject().put("turns", a).put("connection", connectionId)
                    .put("model", modelId).put("image", imageMode).put("lastRoute", lastRoute);
            String name = turns.get(0).text.replace('\n', ' ').trim();
            if (name.length() > 55) name = name.substring(0, 55);
            JSONArray h = history(), b = new JSONArray().put(new JSONObject().put("id", id).put("title", name));
            for (int i = 0; i < h.length(); i++) {
                JSONObject item = h.optJSONObject(i);
                if (item != null && !id.equals(item.optString("id"))) b.put(item);
            }
            TPAiStore.putPrivate(prefix() + "thread_" + id, data.toString());
            TPAiStore.putPrivate(prefix() + "history", b.toString());
            TPAiStore.putPrivate(prefix() + "last", id);
        } catch (Exception error) {
            notice(tr("Не удалось сохранить историю на устройстве.", "Could not save history on this device."));
        }
    }

    private void historyDialog() {
        if (request != null || importing) return;
        JSONArray history = history();
        LinearLayout rows = column();
        rows.addView(sheetHeading(tr("История чатов", "Chat history")));
        final org.telegram.ui.ActionBar.BottomSheet[] ref = new org.telegram.ui.ActionBar.BottomSheet[1];
        rows.addView(sheetRow("＋", tr("Новый чат", "New chat"), tr("Начать разговор с чистого листа", "Start a new conversation"), () -> {
            ref[0].dismiss(); changeThread("");
        }));
        ScrollView list = new ScrollView(host);
        list.setVerticalScrollBarEnabled(false);
        LinearLayout items = column();
        list.addView(items);
        for (int i = 0; i < history.length(); i++) {
            JSONObject entry = history.optJSONObject(i);
            if (entry == null) continue;
            final String key = entry.optString("id"), name = entry.optString("title");
            items.addView(sheetRow(id.equals(key) ? "●" : "≡", name,
                    id.equals(key) ? tr("Текущий чат", "Current chat") : "", () -> {
                ref[0].dismiss(); if (!id.equals(key)) changeThread(key);
            }));
        }
        if (history.length() > 0) rows.addView(list, new LinearLayout.LayoutParams(-1, Math.min(dp(348), dp(54 * history.length()))));
        ref[0] = createSheet(rows); showDialog(ref[0]);
    }

    private void changeThread(String thread) {
        if (!alive()) return;
        dropAttachment(); ++revision;
        if (thread.isEmpty()) startEmpty();
        else {
            if (!load(thread)) { notice(tr("Не удалось открыть чат", "Could not open chat")); return; }
            TPAiStore.putPrivate(prefix() + "last", id);
        }
        input.setText(""); notice(""); renderControls(); renderTurns();
    }

    private android.app.AlertDialog.Builder dialog(String title) {
        return new android.app.AlertDialog.Builder(host, android.R.style.Theme_Material_Dialog_Alert).setTitle(title);
    }

    private TextView text(String value, int size, int color) {
        TextView t = new TextView(host);
        t.setText(value); t.setTextSize(size); t.setTextColor(color);
        return t;
    }

    private TextView control(String value, Runnable action) {
        TextView t = text(value, 13, PolygonDesign.PRIMARY);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setPadding(dp(8), 0, dp(8), 0);
        t.setBackground(PolygonDesign.row(PolygonDesign.PINNED, 10));
        t.setOnClickListener(v -> action.run());
        return t;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(host);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView chip(String value, Runnable action) {
        TextView out = text(value, 14, PolygonDesign.PRIMARY);
        out.setPadding(dp(14), dp(4), dp(14), dp(4));
        out.setGravity(Gravity.CENTER);
        out.setMinHeight(dp(40));
        out.setBackground(PolygonDesign.row(PolygonDesign.PINNED, 18));
        out.setOnClickListener(v -> action.run());
        return out;
    }

    private TextView icon(String glyph, String hint, boolean accent, Runnable action) {
        TextView out = text(glyph, 23, accent ? PolygonDesign.BASE : PolygonDesign.PRIMARY);
        out.setGravity(Gravity.CENTER);
        out.setIncludeFontPadding(false);
        out.setContentDescription(hint);
        out.setBackground(PolygonDesign.row(accent ? PolygonDesign.ACCENT : PolygonDesign.PINNED, 24));
        out.setOnClickListener(v -> action.run());
        return out;
    }

    private TextView sheetHeading(String title) {
        TextView t = text(title, 19, PolygonDesign.PRIMARY);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(dp(10), dp(14), dp(10), dp(8));
        return t;
    }

    private org.telegram.ui.ActionBar.BottomSheet createSheet(LinearLayout pane) {
        pane.setPadding(dp(12), dp(4), dp(12), dp(12));
        return new org.telegram.ui.ActionBar.BottomSheet.Builder(host, false, getResourceProvider())
                .setCustomView(pane).create();
    }

    private View sheetRow(String glyph, String label, String detail, Runnable click) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(54));
        row.setPadding(dp(8), dp(4), dp(8), dp(4));
        TextView mark = text(glyph, 20, PolygonDesign.ACCENT);
        mark.setGravity(Gravity.CENTER);
        row.addView(mark, new LinearLayout.LayoutParams(dp(38), dp(42)));
        LinearLayout strings = column();
        TextView first = text(label, 16, PolygonDesign.PRIMARY);
        first.setSingleLine(true);
        first.setEllipsize(android.text.TextUtils.TruncateAt.END);
        strings.addView(first);
        if (!detail.isEmpty()) {
            TextView sub = text(detail, 12, PolygonDesign.SECONDARY);
            sub.setMaxLines(2);
            strings.addView(sub);
        }
        row.addView(strings, new LinearLayout.LayoutParams(0, -2, 1));
        row.setOnClickListener(v -> click.run());
        return row;
    }

    private void routeSheet() {
        if (request != null || importing) return;
        TPAiStore.Connection c = currentConnection();
        LinearLayout pane = column();
        pane.addView(sheetHeading(tr("Модель и подключение", "Model and connection")));
        final org.telegram.ui.ActionBar.BottomSheet[] ref = new org.telegram.ui.ActionBar.BottomSheet[1];
        pane.addView(sheetRow("◈", tr("Модель", "Model"), modelId, () -> { ref[0].dismiss(); pickModel(); }));
        pane.addView(sheetRow("↔", tr("Подключение", "Connection"), c == null ? "" : c.title(),
                () -> { ref[0].dismiss(); pickConnection(); }));
        pane.addView(sheetRow("⚙", tr("Настроить подключения", "Manage connections"), "",
                () -> { ref[0].dismiss(); presentFragment(new TelePremiumAiActivity()); }));
        ref[0] = createSheet(pane); showDialog(ref[0]);
    }

    private boolean nearBottom() {
        return scroll == null || stack == null || stack.getHeight() - (scroll.getScrollY() + scroll.getHeight()) < dp(110);
    }

    private void scrollBottom() {
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, Math.max(0, stack.getHeight() - scroll.getHeight())));
    }

    private void notice(String message) {
        if (status == null) return;
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void renderSend() {
        if (send == null || input == null) return;
        boolean busy = request != null;
        send.setText(busy ? "■" : "↑");
        send.setContentDescription(busy ? tr("Остановить ответ", "Stop response") : tr("Отправить", "Send"));
        send.setEnabled(busy || !importing && (input.getText().toString().trim().length() > 0 || attached != null));
        send.setAlpha(send.isEnabled() ? 1f : .42f);
    }

    private void renderControls() {
        TPAiStore.Connection c = currentConnection();
        modelBar.setText(modelId.isEmpty() ? tr("Выбрать модель  ▾", "Choose model  ▾") : modelId + "  ▾");
        modelBar.setContentDescription((c == null ? "" : c.title() + " · ") + tr("Выбрать модель и подключение", "Select model and connection"));
        input.setHint(imageMode ? tr("Опиши изображение", "Describe an image") : tr("Спроси что угодно", "Ask anything"));
        mode.setVisibility(imageMode ? View.VISIBLE : View.GONE);
        mode.setText(tr("✧  Создание изображения  ×", "✧  Create image  ×"));
        attachment.setVisibility(attached == null ? View.GONE : View.VISIBLE);
        if (attached != null) attachment.setText("↳  " + attached.optString("name") + "   ×");
        renderSend();
    }

    private void renderTurns() { renderTurns(true); }

    private void renderTurns(boolean toBottom) {
        stack.removeAllViews();
        stack.setGravity(turns.isEmpty() ? Gravity.CENTER : Gravity.TOP);
        liveText = null;
        if (turns.isEmpty()) addWelcome();
        if (turns.size() > visibleTurns)
            stack.addView(chip(tr("Предыдущие сообщения", "Earlier messages"), () -> {
                visibleTurns += 30; renderTurns(false); scroll.post(() -> scroll.scrollTo(0, 0));
            }), new LinearLayout.LayoutParams(-1, dp(42)));
        for (int i = Math.max(0, turns.size() - visibleTurns); i < turns.size(); i++)
            addTurn(turns.get(i), i >= turns.size() - 6);
        if (toBottom && !turns.isEmpty()) scrollBottom();
        if (turns.isEmpty()) scroll.scrollTo(0, 0);
    }

    private void addWelcome() {
        ImageView mark = new ImageView(host);
        mark.setImageResource(R.drawable.polygon_start_mark);
        mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams logo = new LinearLayout.LayoutParams(dp(76), dp(76));
        logo.gravity = Gravity.CENTER_HORIZONTAL;
        logo.bottomMargin = dp(4);
        stack.addView(mark, logo);
        TextView h = text(tr("Чем помочь?", "How can I help?"), 28, PolygonDesign.PRIMARY);
        h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        h.setGravity(Gravity.CENTER);
        h.setIncludeFontPadding(false);
        stack.addView(h, new LinearLayout.LayoutParams(-1, -2));
        TextView subtitle = text(tr("Текст, файлы и изображения в одном чате", "Text, files and images in one chat"), 14, PolygonDesign.SECONDARY);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setIncludeFontPadding(false);
        subtitle.setPadding(dp(12), dp(8), dp(12), dp(16));
        stack.addView(subtitle, new LinearLayout.LayoutParams(-1, -2));
        addSuggestion(tr("Написать черновик", "Draft something"), () -> template(tr("Помоги написать ", "Help me write ")));
        addSuggestion(tr("Разобрать файл", "Analyze a file"), () -> pickFile(false));
        addSuggestion(tr("Создать изображение", "Create an image"), () -> {
            if (!imageMode) toggleImageMode();
        });
    }

    private void addSuggestion(String label, Runnable action) {
        TextView tile = chip(label, action);
        tile.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        tile.setBackground(PolygonDesign.panel(PolygonDesign.SURFACE, 18, PolygonDesign.LINE));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(46));
        p.bottomMargin = dp(8);
        stack.addView(tile, p);
    }

    private void template(String value) {
        if (input.length() == 0 && !insertingSuggestion) {
            insertingSuggestion = true;
            input.setText(value);
            insertingSuggestion = false;
        }
        input.requestFocus();
        input.setSelection(input.length());
        AndroidUtilities.showKeyboard(input);
    }

    private void addTurn(Turn turn, boolean showPreview) {
        boolean user = "user".equals(turn.role);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        if (user) box.setBackground(PolygonDesign.row(PolygonDesign.PINNED, 21));
        box.setPadding(dp(user ? 15 : 5), dp(8), dp(user ? 15 : 5), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(user ? -2 : -1, -2);
        p.gravity = user ? Gravity.END : Gravity.START;
        p.setMargins(user ? dp(40) : 0, dp(8), 0, dp(7));
        stack.addView(box, p);
        if (!user) {
            TextView label = text(turn.label.isEmpty() ? "Polygon AI" : turn.label, 12, PolygonDesign.SECONDARY);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            box.addView(label);
        }
        if (user || turn == running) {
            TextView message = replyText(turn.text);
            box.addView(message);
            if (turn == running) liveText = message;
        } else if (!turn.text.isEmpty()) {
            addFormattedReply(box, turn.text);
        }
        if (!turn.error.isEmpty()) {
            box.addView(text(turn.error, 13, PolygonDesign.SECONDARY));
            if (!user && turn == turns.get(turns.size() - 1))
                box.addView(control(tr("Повторить", "Retry"), this::retry),
                        new LinearLayout.LayoutParams(-1, dp(36)));
        }
        try {
            JSONObject a = new JSONArray(turn.attachments).optJSONObject(0);
            if (a != null) box.addView(text("↳ " + a.optString("name"), 13, PolygonDesign.SECONDARY));
        } catch (Exception ignored) { }
        File image = local(turn.file);
        if (image != null) {
            if (showPreview) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(image.getPath(), o);
                if (o.outWidth > 0 && o.outHeight > 0) {
                    o.inSampleSize = 1;
                    while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 640) o.inSampleSize *= 2;
                    o.inJustDecodeBounds = false;
                    ImageView view = new ImageView(host);
                    view.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    view.setImageBitmap(BitmapFactory.decodeFile(image.getPath(), o));
                    box.addView(view, new LinearLayout.LayoutParams(-1, dp(200)));
                }
            }
            box.addView(control(tr("Сохранить изображение", "Save image"), () -> exportImage(image)),
                    new LinearLayout.LayoutParams(-1, dp(40)));
        }
        if (!user && !turn.text.isEmpty() && turn != running) {
            LinearLayout actions = new LinearLayout(host);
            TextView copyButton = icon("▢", tr("Копировать ответ", "Copy response"), false, () -> copy(turn.text));
            actions.addView(copyButton, new LinearLayout.LayoutParams(dp(44), dp(38)));
            LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, -2);
            bar.topMargin = dp(6);
            box.addView(actions, bar);
        }
    }

    private TextView replyText(CharSequence value) {
        TextView v = text("", 16, PolygonDesign.PRIMARY);
        v.setText(value);
        v.setLineSpacing(dp(3), 1.07f);
        v.setTextIsSelectable(true);
        v.setPadding(0, dp(3), 0, dp(3));
        return v;
    }

    private void addFormattedReply(LinearLayout box, String raw) {
        // Fenced code is inert. No WebView, network load or SVG execution.
        java.util.regex.Matcher blocks = java.util.regex.Pattern.compile(
                "(?ms)^\\s*```([^\\r\\n]*)\\R(.*?)(?:^\\s*```[ \t]*(?:\\R|$)|\\z)").matcher(raw);
        int end = 0;
        while (blocks.find()) {
            addFormattedProse(box, raw.substring(end, blocks.start()));
            String code = blocks.group(2).trim();
            String lang = blocks.group(1).trim();
            if (lang.isEmpty()) lang = tr("Код", "Code");
            LinearLayout panel = column();
            panel.setPadding(dp(12), dp(8), dp(12), dp(8));
            panel.setBackground(PolygonDesign.panel(PolygonDesign.SURFACE, 14, PolygonDesign.LINE));
            panel.addView(text(lang, 12, PolygonDesign.ACCENT));
            TextView peek = replyText(code);
            peek.setTypeface(android.graphics.Typeface.MONOSPACE);
            peek.setTextSize(12);
            peek.setMaxLines(6);
            peek.setEllipsize(android.text.TextUtils.TruncateAt.END);
            panel.addView(peek);
            LinearLayout actions = new LinearLayout(host);
            actions.addView(chip(tr("Открыть код", "View code"), () -> showCode(code)), new LinearLayout.LayoutParams(0, dp(40), 1));
            actions.addView(chip(tr("Копировать", "Copy"), () -> copy(code)), new LinearLayout.LayoutParams(0, dp(40), 1));
            panel.addView(actions);
            LinearLayout.LayoutParams card = new LinearLayout.LayoutParams(-1, -2);
            card.setMargins(0, dp(8), 0, dp(8));
            box.addView(panel, card);
            end = blocks.end();
        }
        addFormattedProse(box, raw.substring(end));
    }

    private void addFormattedProse(LinearLayout box, String source) {
        if (source.trim().isEmpty()) return;
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        for (String original : source.trim().split("\n", -1)) {
            if (out.length() > 0) out.append('\n');
            String line = original.replaceFirst("^[ \t]*[-*] ", "• ");
            boolean heading = line.matches("^#{1,6} .+");
            if (heading) line = line.replaceFirst("^#{1,6} ", "");
            int lineStart = out.length();
            java.util.regex.Matcher inline = java.util.regex.Pattern.compile("\\*\\*([^*]+)\\*\\*|`([^`]+)`").matcher(line);
            int at = 0;
            while (inline.find()) {
                out.append(line, at, inline.start());
                int start = out.length();
                out.append(inline.group(1) == null ? inline.group(2) : inline.group(1));
                out.setSpan(inline.group(1) == null ? new android.text.style.TypefaceSpan("monospace")
                        : new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        start, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                at = inline.end();
            }
            out.append(line, at, line.length());
            if (heading && out.length() > lineStart) {
                out.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), lineStart, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new android.text.style.RelativeSizeSpan(1.18f), lineStart, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        box.addView(replyText(out));
    }

    private void showCode(String code) {
        ScrollView wrapper = new ScrollView(host);
        TextView body = replyText(code);
        body.setTypeface(android.graphics.Typeface.MONOSPACE);
        body.setPadding(dp(18), dp(10), dp(18), dp(10));
        wrapper.addView(body);
        dialog(tr("Код", "Code")).setView(wrapper)
                .setPositiveButton(tr("Копировать", "Copy"), (d, which) -> copy(code))
                .setNegativeButton(tr("Закрыть", "Close"), null).show();
    }

    private void pickConnection() {
        if (request != null || importing) return;
        List<TPAiStore.Connection> list = TPAiStore.list();
        if (list.isEmpty()) { presentFragment(new TelePremiumAiActivity()); return; }
        String[] items = new String[list.size() + 1];
        for (int i = 0; i < list.size(); i++) items[i] = list.get(i).title();
        items[list.size()] = tr("Настроить подключения", "Manage connections");
        dialog(tr("AI-подключение", "AI connection")).setItems(items, (d, i) -> {
            if (i == list.size()) { presentFragment(new TelePremiumAiActivity()); return; }
            TPAiStore.Connection c = list.get(i);
            connectionId = c.id; modelId = c.model == null ? "" : c.model; save(); renderControls();
            if (!TPOmni.chatSupportsModel(c, modelId, imageMode)) pickModel();
        }).show();
    }

    private void pickModel() {
        if (request != null || browsing || importing) return;
        TPAiStore.Connection c = currentConnection();
        if (c == null) { pickConnection(); return; }
        browsing = true;
        boolean image = imageMode;
        long token = revision;
        notice(tr("Загружаем модели…", "Loading models…"));
        TPAiClient.async(() -> TPAiClient.models(c), (models, err) -> {
            browsing = false;
            if (!alive() || token != revision || !c.id.equals(connectionId) || imageMode != image) return;
            LinkedHashSet<String> values = new LinkedHashSet<>();
            if (models != null) values.addAll(models);
            if (c.model != null) values.add(c.model);
            if (image && "yandex".equals(c.providerId) && c.scope != null && !c.scope.isEmpty())
                values.add("art://" + c.scope + "/yandex-art/latest");
            final String[] available = values.stream().filter(m -> TPOmni.chatSupportsModel(c, m, image)).limit(800).toArray(String[]::new);
            if (available.length == 0) {
                notice(tr("Подключение не вернуло подходящих моделей.", "The connection returned no compatible models."));
                return;
            }
            notice(err == null ? "" : tr("Список не обновился; доступна сохранённая модель.", "Catalog unavailable; showing the saved model."));
            showModelPicker(c, available);
        });
    }

    private void showModelPicker(TPAiStore.Connection c, String[] models) {
        LinearLayout pane = column();
        pane.addView(sheetHeading(tr("Выбери модель", "Choose model")));
        EditText search = new EditText(host);
        search.setSingleLine(true);
        search.setTextSize(15);
        search.setTextColor(PolygonDesign.PRIMARY);
        search.setHintTextColor(PolygonDesign.SECONDARY);
        search.setHint(tr("Найти модель", "Find model"));
        search.setPadding(dp(13), 0, dp(13), 0);
        search.setBackground(PolygonDesign.panel(PolygonDesign.SURFACE, 14, PolygonDesign.LINE));
        pane.addView(search, new LinearLayout.LayoutParams(-1, dp(45)));
        android.widget.ListView list = new android.widget.ListView(host);
        list.setDivider(null);
        List<String> visible = new ArrayList<>(Arrays.asList(models));
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<String>(host,
                android.R.layout.simple_list_item_1, visible) {
            @Override public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView row = convertView instanceof TextView ? (TextView) convertView
                        : text("", 15, PolygonDesign.PRIMARY);
                String value = getItem(position);
                row.setText(modelId.equals(value) ? "✓  " + value : value);
                row.setTextColor(modelId.equals(value) ? PolygonDesign.ACCENT : PolygonDesign.PRIMARY);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setSingleLine(true);
                row.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.setPadding(dp(12), dp(6), dp(8), dp(6));
                row.setMinHeight(dp(48));
                return row;
            }
        };
        list.setAdapter(adapter);
        pane.addView(list, new LinearLayout.LayoutParams(-1, Math.min(dp(382), dp(models.length * 48))));
        org.telegram.ui.ActionBar.BottomSheet sheet = createSheet(pane);
        list.setOnItemClickListener((parent, row, position, rowId) -> {
            if (!alive() || !c.id.equals(connectionId)) return;
            String target = adapter.getItem(position);
            if (target == null) return;
            modelId = target; save(); renderControls();
            AndroidUtilities.hideKeyboard(search);
            sheet.dismiss();
        });
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                String terms = text.toString().trim().toLowerCase(java.util.Locale.ROOT);
                visible.clear();
                for (String model : models) if (model.toLowerCase(java.util.Locale.ROOT).contains(terms)) visible.add(model);
                adapter.notifyDataSetChanged();
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
        pane.setFocusableInTouchMode(true);
        pane.requestFocus();
        showDialog(sheet);
    }

    private void composerMenu() {
        if (request != null || importing) return;
        AndroidUtilities.hideKeyboard(input);
        LinearLayout pane = column();
        pane.setFocusableInTouchMode(true);
        pane.requestFocus();
        TextView heading = sheetHeading(tr("Добавить в чат", "Add to chat"));
        heading.setPadding(dp(4), dp(12), dp(4), dp(12));
        pane.addView(heading);
        final org.telegram.ui.ActionBar.BottomSheet[] ref = new org.telegram.ui.ActionBar.BottomSheet[1];
        LinearLayout shortcuts = new LinearLayout(host);
        addAttachmentTile(shortcuts, R.drawable.outline_attach_camera_24, tr("Камера", "Camera"), () -> { ref[0].dismiss(); capturePhoto(); });
        addAttachmentTile(shortcuts, R.drawable.msg_gallery, tr("Фото", "Photos"), () -> { ref[0].dismiss(); pickFile(true); });
        addAttachmentTile(shortcuts, R.drawable.tp_cloud_document, tr("Файлы", "Files"), () -> { ref[0].dismiss(); pickFile(false); });
        LinearLayout.LayoutParams shortcutLayout = new LinearLayout.LayoutParams(-1, dp(72));
        shortcutLayout.bottomMargin = dp(8);
        pane.addView(shortcuts, shortcutLayout);
        pane.addView(sheetRow("✧", imageMode ? tr("Вернуться к тексту", "Back to text") : tr("Создать изображение", "Create image"), "",
                () -> { ref[0].dismiss(); toggleImageMode(); }));
        pane.addView(sheetRow("≡", tr("Черновик статьи", "Draft an article"), "",
                () -> { ref[0].dismiss(); imageMode = false; renderControls(); template(tr("Напиши статью в Markdown на тему: ", "Write a Markdown article about: ")); }));
        ref[0] = createSheet(pane); showDialog(ref[0]);
    }

    private void addAttachmentTile(LinearLayout row, int drawable, String label, Runnable action) {
        LinearLayout tile = column();
        tile.setGravity(Gravity.CENTER);
        tile.setContentDescription(label);
        tile.setBackground(PolygonDesign.panel(PolygonDesign.SURFACE, 16, PolygonDesign.LINE));
        ImageView image = new ImageView(host);
        image.setImageResource(drawable);
        image.setColorFilter(PolygonDesign.PRIMARY);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(image, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView caption = text(label, 13, PolygonDesign.PRIMARY);
        caption.setIncludeFontPadding(false);
        caption.setGravity(Gravity.CENTER);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams captionLayout = new LinearLayout.LayoutParams(-1, -2);
        captionLayout.topMargin = dp(6);
        tile.addView(caption, captionLayout);
        tile.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams tileLayout = new LinearLayout.LayoutParams(0, -1, 1);
        if (row.getChildCount() > 0) tileLayout.setMarginStart(dp(8));
        row.addView(tile, tileLayout);
    }

    private void toggleImageMode() {
        if (request != null || importing) return;
        if (!imageMode && attached != null) {
            notice(tr("Убери вложение, чтобы перейти к генерации.", "Remove the attachment before switching to image generation."));
            return;
        }
        imageMode = !imageMode; save(); renderControls();
        if (imageMode && (currentConnection() == null || !TPOmni.chatSupportsModel(currentConnection(), modelId, true)))
            routeSheet();
    }

    private void pickFile(boolean photo) {
        if (request != null || importing) return;
        if (imageMode) {
            notice(tr("Для вложений переключись в текстовый чат.", "Switch to text chat to add attachments."));
            return;
        }
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(photo ? "image/*" : "*/*");
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.putExtra(Intent.EXTRA_MIME_TYPES, photo
                ? new String[]{"image/jpeg", "image/png", "image/webp"}
                : new String[]{"image/jpeg", "image/png", "image/webp", "text/*", "application/json", "application/pdf"});
        try { startActivityForResult(picker, PICK); }
        catch (RuntimeException e) { notice(tr("На устройстве нет выбора файлов.", "File picker is unavailable on this device.")); }
    }

    private void capturePhoto() {
        if (request != null || importing || imageMode || getParentActivity() == null) {
            if (imageMode) notice(tr("Для фото с камеры переключись в текстовый чат.", "Switch to text chat to attach a camera photo."));
            return;
        }
        if (android.os.Build.VERSION.SDK_INT >= 23 && host.checkSelfPermission(android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            getParentActivity().requestPermissions(new String[]{android.Manifest.permission.CAMERA}, CAMERA_PERMISSION);
            return;
        }
        try {
            File dir = new File(host.getCacheDir(), "sharing");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException();
            if (cameraFile != null) cameraFile.delete();
            cameraFile = File.createTempFile("polygon_chat_camera_", ".jpg", dir);
            cameraUri = androidx.core.content.FileProvider.getUriForFile(host, host.getPackageName() + ".provider", cameraFile);
            Intent camera = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
            camera.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, cameraUri);
            camera.setClipData(ClipData.newRawUri("Polygon Core", cameraUri));
            camera.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(camera, CAMERA);
        } catch (Exception ignored) {
            clearCamera();
            notice(tr("Не удалось открыть камеру. Можно выбрать фото.", "Could not open the camera. You can choose a photo."));
        }
    }

    @Override public void onRequestPermissionsResultFragment(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResultFragment(requestCode, permissions, results);
        if (requestCode == CAMERA_PERMISSION && alive()) {
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) capturePhoto();
            else notice(tr("Доступ к камере не выдан.", "Camera permission was not granted."));
        }
    }

    private void clearCamera() {
        if (cameraUri != null) host.revokeUriPermission(cameraUri,
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (cameraFile != null) cameraFile.delete();
        cameraFile = null; cameraUri = null;
    }

    private void retry() {
        if (request != null || importing || turns.size() < 2 || !alive()) return;
        Turn previous = turns.get(turns.size() - 2);
        if (!"user".equals(previous.role)) return;
        if (input.length() > 0 || attached != null) {
            notice(tr("Сначала закончи текущий черновик.", "Finish your current draft first."));
            return;
        }
        imageMode = "image_prompt".equals(previous.kind);
        input.setText(previous.text);
        try {
            JSONObject former = new JSONArray(previous.attachments).optJSONObject(0);
            if (former != null) {
                File original = local(former.optString("path"));
                if (original == null) { notice(tr("Выбери вложение снова.", "Choose the attachment again.")); return; }
                importing = true;
                TPAiClient.async(() -> {
                    File duplicate = File.createTempFile("attach_", ".bin", root());
                    try {
                        try (InputStream in = new java.io.FileInputStream(original); OutputStream out = new FileOutputStream(duplicate)) {
                            byte[] buf = new byte[8192];
                            for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
                        }
                        return new JSONObject(former.toString()).put("path", duplicate.getPath());
                    } catch (Exception e) { duplicate.delete(); throw e; }
                }, (value, err) -> {
                    importing = false;
                    if (!alive()) { if (value != null) { File f = local(value.optString("path")); if (f != null) f.delete(); } return; }
                    if (err == null) attached = value;
                    notice(err == null ? tr("Проверь черновик и отправь снова.", "Review the draft and resend.")
                            : tr("Выбери вложение снова.", "Choose the attachment again."));
                    renderControls();
                });
                return;
            }
        } catch (Exception ignored) { }
        notice(tr("Проверь черновик и отправь снова.", "Review the draft and resend."));
        renderControls();
    }

    private void sendOrStop() {
        if (!alive()) return;
        if (request != null) { stop(); return; }
        if (importing) return;
        String prompt = input.getText().toString().trim();
        if (prompt.isEmpty() && attached == null) return;
        if (turns.size() >= MAX_TURNS || !roomForThread()) {
            notice(tr("Лимит локальной истории. Экспортируй старый чат и освободи место.",
                      "Local history limit. Export an old chat and free a slot."));
            return;
        }
        TPAiStore.Connection c = currentConnection();
        if (c == null) { pickConnection(); return; }
        if (!TPOmni.chatSupportsModel(c, modelId, imageMode)) { pickModel(); return; }
        final String currentModel = modelId;
        JSONObject original = attached;
        boolean image = imageMode;
        if (image && original != null) return;
        String route = c.id + "|" + c.baseUrl + "|" + c.scope;
        boolean changed = !image && !lastRoute.isEmpty() && !lastRoute.equals(route);
        final String text = prompt.isEmpty() ? tr("Разбери приложенный файл.", "Analyze the attached file.") : prompt;
        Runnable start = () -> {
            if (!alive() || request != null || attached != original || imageMode != image || !currentModel.equals(modelId)
                    || !c.id.equals(connectionId)) return;
            TPAiStore.Connection live = currentConnection();
            if (live == null || !java.util.Objects.equals(live.baseUrl, c.baseUrl) || !java.util.Objects.equals(live.scope, c.scope)) {
                notice(tr("Подключение изменилось. Выбери его заново.", "Connection changed. Select it again."));
                return;
            }
            begin(live, currentModel, text, route, image, original);
        };
        if (changed || original != null || image) {
            String explanation = image ? tr("Запрос на изображение отправится через ", "Image generation will use ")
                    : changed ? tr("Часть истории этого чата уйдёт в новое подключение: ", "Recent text history will be sent to the new connection: ")
                    : tr("Выбранный файл уйдёт в подключение: ", "The selected file will be sent to: ");
            if (changed && original != null) explanation += c.title() + tr(". Выбранное вложение тоже отправится.", ". The selected attachment is included.");
            else explanation += c.title();
            dialog(tr("Проверка отправки", "Confirm request"))
                    .setMessage(explanation + "\n" + currentModel)
                    .setNegativeButton(tr("Отмена", "Cancel"), null)
                    .setPositiveButton(tr("Отправить", "Send"), (d, w) -> start.run()).show();
        } else start.run();
    }

    private void begin(TPAiStore.Connection c, String model, String prompt, String route, boolean image, JSONObject file) {
        List<TPOmni.ChatInput> context = new ArrayList<>();
        if (!image) {
            int budget = Math.max(0, 42000 - prompt.length());
            for (int i = turns.size() - 1; i >= 0 && context.size() < 22; i--) {
                Turn old = turns.get(i);
                if (!old.kind.isEmpty() || !old.error.isEmpty() || old.text.isEmpty()) continue;
                if (old.text.length() > budget) break;
                context.add(0, new TPOmni.ChatInput(old.role, old.text, "[]"));
                budget -= old.text.length();
            }
            while (!context.isEmpty() && !"user".equals(context.get(0).getRole())) context.remove(0);
        }
        Turn user = new Turn("user", prompt, "");
        if (image) user.kind = "image_prompt";
        if (file != null) user.attachments = new JSONArray().put(file).toString();
        context.add(new TPOmni.ChatInput("user", prompt, user.attachments));
        turns.add(user);
        attached = null;
        input.setText("");
        if (!image) lastRoute = route;
        save();
        Turn answer = new Turn("assistant", "", c.title() + " · " + model);
        if (image) answer.kind = "image";
        turns.add(answer);
        long token = ++revision;
        running = answer;
        notice(image ? tr("Создаём изображение…", "Creating image…") : tr("Ожидаем ответ…", "Waiting for response…"));
        renderTurns();
        request = TPOmni.startChat(c, model, id.hashCode() & 0xffffffffL, context, image, new TPOmni.ChatCallback() {
            @Override public void onText(String text) {
                if (!alive() || revision != token || running != answer) return;
                boolean follow = nearBottom();
                answer.text = limit(text);
                if (liveText != null) liveText.setText(answer.text);
                notice("");
                if (follow) scrollBottom();
            }
            @Override public void onResult(String text, File result, String error) {
                if (!alive() || revision != token || running != answer) {
                    if (result != null) result.delete();
                    return;
                }
                if (error == null) {
                    answer.text = limit(text);
                    if (result != null) answer.file = result.getPath();
                } else {
                    answer.error = image && "400".equals(error)
                            ? tr("Подключение отклонило запрос на изображение. Попробуй другую модель или подключение.",
                                 "The connection rejected the image request. Try another model or connection.")
                            : tr("Не удалось получить ответ. Проверь модель и подключение.",
                                 "Could not get a response. Check the model and connection.");
                    if (!error.isEmpty()) answer.error += " (HTTP " + error + ")";
                }
                boolean follow = nearBottom();
                int position = scroll.getScrollY();
                running = null; request = null; save(); notice(""); renderControls(); renderTurns(follow);
                if (!follow) scroll.post(() -> scroll.scrollTo(0, position));
            }
        });
        renderControls();
    }

    private static String limit(String text) {
        return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
    }

    private void stop() {
        ++revision;
        Job pending = request;
        request = null;
        if (pending != null) pending.cancel((java.util.concurrent.CancellationException) null);
        if (running != null) running.error = tr("Ответ остановлен", "Response stopped");
        running = null;
        save(); notice(""); renderControls(); renderTurns();
    }

    private File root() { return new File(host.getFilesDir(), "attachments/polygon-chat"); }
    private File local(String path) {
        if (path == null || path.isEmpty()) return null;
        try {
            File f = new File(path).getCanonicalFile();
            return f.getPath().startsWith(root().getCanonicalPath() + File.separator) && f.isFile() ? f : null;
        } catch (Exception e) { return null; }
    }

    private void dropAttachment() {
        JSONObject a = attached; attached = null;
        if (a != null) { File f = local(a.optString("path")); if (f != null) f.delete(); }
        if (attachment != null) renderControls();
    }

    private JSONObject importFile(Uri uri) throws Exception {
        String mime = host.getContentResolver().getType(uri);
        if (mime == null) throw new IllegalArgumentException();
        boolean text = mime.startsWith("text/") || mime.equals("application/json");
        if (!(text || mime.equals("application/pdf") || Arrays.asList("image/jpeg", "image/png", "image/webp").contains(mime)))
            throw new IllegalArgumentException();
        String name = "";
        try (Cursor c = host.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        }
        if (name == null || name.isEmpty()) name = "attachment";
        name = name.replaceAll("[\\p{Cntrl}]", " ");
        if (name.length() > 120) name = name.substring(0, 120);
        File dir = root();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException();
        File file = File.createTempFile("attach_", ".bin", dir);
        long total = 0;
        try (InputStream in = host.getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(file)) {
            if (in == null) throw new IllegalArgumentException();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1; ) {
                total += n;
                if (total > (text ? 512_000 : MAX_FILE)) throw new IllegalArgumentException();
                out.write(buffer, 0, n);
            }
            if (total == 0) throw new IllegalArgumentException();
            return new JSONObject().put("path", file.getPath()).put("name", name).put("mime", mime).put("size", total);
        } catch (Exception e) { file.delete(); throw e; }
    }

    private void more() {
        if (request != null || importing) return;
        String[] a = {tr("Новый чат или история", "New chat or history"),
                tr("Экспорт чата в Markdown", "Export chat as Markdown"),
                tr("AI-подключения", "AI connections"),
                tr("Удалить этот чат", "Delete this chat")};
        dialog(title()).setItems(a, (d, which) -> {
            if (which == 0) historyDialog();
            if (which == 1) export();
            if (which == 2) presentFragment(new TelePremiumAiActivity());
            if (which == 3 && !turns.isEmpty()) dialog(tr("Удалить локальный чат?", "Delete this local chat?"))
                    .setNegativeButton(tr("Отмена", "Cancel"), null)
                    .setPositiveButton(tr("Удалить", "Delete"), (dd, w) -> deleteCurrent()).show();
        }).show();
    }

    private void deleteCurrent() {
        if (!alive() || request != null) return;
        try {
            JSONArray h = history(), rest = new JSONArray();
            for (int i = 0; i < h.length(); i++) {
                JSONObject item = h.optJSONObject(i);
                if (item != null && !id.equals(item.optString("id"))) rest.put(item);
            }
            TPAiStore.erasePrivatePrefix(prefix() + "thread_" + id);
            TPAiStore.putPrivate(prefix() + "history", rest.toString());
            TPAiStore.putPrivate(prefix() + "last", "");
            for (Turn t : turns) {
                File image = local(t.file);
                if (image != null) image.delete();
                JSONObject a = new JSONArray(t.attachments).optJSONObject(0);
                File f = a == null ? null : local(a.optString("path"));
                if (f != null) f.delete();
            }
            dropAttachment(); startEmpty(); input.setText(""); renderControls(); renderTurns();
        } catch (Exception error) { notice(tr("Не удалось удалить чат.", "Could not delete chat.")); }
    }

    private void copy(String text) {
        ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(title(), text));
        Toast.makeText(host, tr("Скопировано", "Copied"), Toast.LENGTH_SHORT).show();
    }

    private void export() {
        if (turns.isEmpty()) return;
        StringBuilder md = new StringBuilder("# Polygon Core · AI Chat\n");
        for (Turn t : turns) md.append("\n## ").append("user".equals(t.role) ? tr("Ты", "You") : t.label)
                .append("\n\n").append(t.text).append('\n');
        exportPending = md.toString();
        createDocument("text/markdown", "Polygon-chat.md", EXPORT);
    }

    private void exportImage(File image) {
        imageExportPending = image;
        String mime = image.getName().endsWith(".png") ? "image/png" : image.getName().endsWith(".webp") ? "image/webp" : "image/jpeg";
        createDocument(mime, "Polygon-" + image.getName(), EXPORT_IMAGE);
    }

    private void createDocument(String mime, String name, int code) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(intent, code);
    }

    @Override public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        Uri uri = data == null ? null : data.getData();
        if (requestCode == CAMERA) {
            if (resultCode == Activity.RESULT_OK && cameraUri != null && cameraFile != null && cameraFile.length() > 0 && alive()) {
                consumeAttachment(cameraUri, true);
            } else clearCamera();
            return;
        }
        if (requestCode == EXPORT || requestCode == EXPORT_IMAGE) {
            final String md = exportPending;
            final File image = imageExportPending;
            exportPending = null; imageExportPending = null;
            if (resultCode != Activity.RESULT_OK || uri == null || !alive()) return;
            TPAiClient.async(() -> {
                try (OutputStream out = host.getContentResolver().openOutputStream(uri, "w")) {
                    if (out == null) throw new IllegalStateException();
                    if (requestCode == EXPORT && md != null) out.write(md.getBytes(StandardCharsets.UTF_8));
                    else if (requestCode == EXPORT_IMAGE && image != null) {
                        try (InputStream in = new java.io.FileInputStream(image)) {
                            byte[] buf = new byte[8192];
                            for (int n; (n = in.read(buf)) != -1;) out.write(buf, 0, n);
                        }
                    } else throw new IllegalStateException();
                }
                return true;
            }, (value, err) -> { if (alive()) notice(err == null ? tr("Сохранено", "Saved") : tr("Не удалось сохранить файл", "Could not save file")); });
        } else if (requestCode == PICK && resultCode == Activity.RESULT_OK && uri != null && alive()) {
            consumeAttachment(uri, false);
        }
    }

    private void consumeAttachment(Uri uri, boolean camera) {
        importing = true;
        renderControls();
        notice(tr("Читаем выбранный файл…", "Reading selected file…"));
        TPAiClient.async(() -> {
            JSONObject info = importFile(uri);
            if (camera) info.put("name", tr("Фото с камеры.jpg", "Camera photo.jpg"));
            return info;
        }, (value, err) -> {
            importing = false;
            if (camera) clearCamera();
            if (!alive()) { if (value != null) { File f = local(value.optString("path")); if (f != null) f.delete(); } return; }
            if (err != null) {
                notice(tr("Поддерживаются фото, PDF и текст. Лимит файла 8 МБ, текста 512 КБ.",
                          "Supports photos, PDF and text. Limit: 8 MB per file, 512 KB for text."));
                renderControls();
                return;
            }
            dropAttachment(); attached = value; notice(""); renderControls();
        });
    }

    @Override public void onResume() {
        super.onResume();
        if (modelBar != null) renderControls();
    }

    @Override public void onFragmentDestroy() {
        if (request != null) stop();
        closed = true;
        ++revision;
        dropAttachment();
        clearCamera();
        super.onFragmentDestroy();
    }
}
