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
    private static final int PICK = 1961, EXPORT = 1962, EXPORT_IMAGE = 1963;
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
    private TextView chooseConnection, chooseModel, send, mode, attachment, status, liveText;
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
        actionBar.createMenu().addItem(1, R.drawable.tp_ic_chat);
        actionBar.createMenu().addItem(2, R.drawable.ic_ab_other);

        LinearLayout root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(6), dp(12), dp(8));
        root.setBackgroundColor(PolygonDesign.BASE);

        LinearLayout toolbar = new LinearLayout(host);
        chooseConnection = control("", this::pickConnection);
        chooseModel = control("", this::pickModel);
        toolbar.addView(chooseConnection, new LinearLayout.LayoutParams(0, dp(44), 1));
        LinearLayout.LayoutParams modelParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        modelParams.leftMargin = dp(6);
        toolbar.addView(chooseModel, modelParams);
        root.addView(toolbar);

        status = text("", 12, PolygonDesign.SECONDARY);
        status.setPadding(dp(6), dp(4), dp(6), dp(4));
        status.setVisibility(View.GONE);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        scroll = new ScrollView(host);
        scroll.setFillViewport(true);
        stack = new LinearLayout(host);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setPadding(0, dp(6), 0, dp(8));
        scroll.addView(stack, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        attachment = control("", this::dropAttachment);
        attachment.setVisibility(View.GONE);
        root.addView(attachment, new LinearLayout.LayoutParams(-1, dp(38)));

        LinearLayout composer = new LinearLayout(host);
        composer.setGravity(Gravity.BOTTOM);
        composer.setBackground(PolygonDesign.panel(PolygonDesign.SURFACE, 14, PolygonDesign.LINE));
        composer.setPadding(dp(4), dp(3), dp(4), dp(3));
        TextView plus = control("+", this::composerMenu);
        plus.setContentDescription(tr("Действия и вложения", "Actions and attachments"));
        composer.addView(plus, new LinearLayout.LayoutParams(dp(44), dp(44)));
        input = new EditText(host);
        input.setTextColor(PolygonDesign.PRIMARY);
        input.setHintTextColor(PolygonDesign.SECONDARY);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setTextSize(15);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMaxLines(6);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(MAX_TEXT)});
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        send = control(tr("Отправить", "Send"), this::sendOrStop);
        send.setTextColor(PolygonDesign.ACCENT);
        composer.addView(send, new LinearLayout.LayoutParams(-2, dp(44)));
        root.addView(composer, new LinearLayout.LayoutParams(-1, -2));
        mode = text("", 11, PolygonDesign.SECONDARY);
        mode.setPadding(dp(5), dp(4), dp(5), 0);
        root.addView(mode, new LinearLayout.LayoutParams(-1, -2));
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
        final JSONArray h = history();
        String[] entries = new String[h.length() + 1];
        entries[0] = tr("+ Новый чат", "+ New chat");
        for (int i = 1; i < entries.length; i++) {
            JSONObject o = h.optJSONObject(i - 1);
            entries[i] = o == null ? "" : o.optString("title");
        }
        dialog(title()).setItems(entries, (d, which) -> {
            if (!alive()) return;
            dropAttachment();
            if (which == 0) startEmpty();
            else {
                JSONObject o = h.optJSONObject(which - 1);
                if (o == null || !load(o.optString("id"))) return;
                TPAiStore.putPrivate(prefix() + "last", id);
            }
            input.setText("");
            renderControls();
            renderTurns();
        }).show();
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

    private void notice(String message) {
        if (status == null) return;
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void renderControls() {
        TPAiStore.Connection c = currentConnection();
        chooseConnection.setText(c == null ? tr("Подключение", "Connection") : c.title());
        chooseModel.setText(modelId.isEmpty() ? tr("Модель", "Model") : modelId);
        send.setText(request == null ? tr("Отправить", "Send") : tr("Стоп", "Stop"));
        mode.setText(imageMode ? tr("Создание изображения", "Image generation") : tr("Ответ модели", "Chat response"));
        input.setHint(imageMode ? tr("Что нарисовать?", "What should I draw?") : tr("Сообщение", "Message"));
        attachment.setVisibility(attached == null ? View.GONE : View.VISIBLE);
        if (attached != null) attachment.setText(attached.optString("name") + "   ×");
    }

    private void renderTurns() {
        stack.removeAllViews();
        liveText = null;
        if (turns.isEmpty()) {
            TextView hint = text(tr("Новый разговор. Выбери модель, напиши вопрос или создай изображение.",
                    "Start here. Pick a model, write a question or create an image."), 15, PolygonDesign.SECONDARY);
            hint.setPadding(dp(12), dp(24), dp(12), dp(12));
            stack.addView(hint);
        }
        if (turns.size() > visibleTurns)
            stack.addView(control(tr("Показать предыдущие сообщения", "Show earlier messages"), () -> {
                visibleTurns += 30; renderTurns(); scroll.post(() -> scroll.scrollTo(0, 0));
            }), new LinearLayout.LayoutParams(-1, dp(42)));
        for (int i = Math.max(0, turns.size() - visibleTurns); i < turns.size(); i++)
            addTurn(turns.get(i), i >= turns.size() - 6);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void addTurn(Turn turn, boolean showPreview) {
        boolean user = "user".equals(turn.role);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(PolygonDesign.panel(user ? PolygonDesign.PINNED : PolygonDesign.SURFACE, 13, PolygonDesign.LINE));
        box.setPadding(dp(13), dp(8), dp(13), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(user ? dp(24) : 0, dp(4), user ? 0 : dp(20), dp(4));
        stack.addView(box, p);
        box.addView(text(user ? tr("Ты", "You") : turn.label, 12, PolygonDesign.ACCENT));
        TextView message = text(turn.text, 15, PolygonDesign.PRIMARY);
        message.setTextIsSelectable(true);
        box.addView(message);
        if (turn == running) liveText = message;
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
        if (!user && !turn.text.isEmpty() && turn != running)
            box.addView(control(tr("Копировать", "Copy"), () -> copy(turn.text)),
                    new LinearLayout.LayoutParams(-1, dp(36)));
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
            dialog(tr("Выбери модель", "Choose model")).setItems(available, (d, i) -> {
                if (!alive() || !c.id.equals(connectionId)) return;
                modelId = available[i]; save(); renderControls();
            }).show();
        });
    }

    private void composerMenu() {
        if (request != null || importing) return;
        String[] choices = {tr("Прикрепить файл или фото", "Attach a file or photo"),
                imageMode ? tr("Перейти в текстовый чат", "Switch to text chat") : tr("Создать изображение", "Create image"),
                tr("Черновик статьи", "Draft an article")};
        dialog(title()).setItems(choices, (d, i) -> {
            if (i == 0) {
                if (imageMode) { notice(tr("Пока генерация принимает только описание.", "Image generation currently takes a text prompt.")); return; }
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*");
                picker.addCategory(Intent.CATEGORY_OPENABLE);
                picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/jpeg", "image/png", "image/webp", "text/*", "application/json", "application/pdf"});
                startActivityForResult(picker, PICK);
            } else {
                if (i == 2) {
                    imageMode = false;
                    if (input.length() == 0) input.setText(tr("Напиши статью в Markdown на тему: ", "Write a Markdown article about: "));
                    input.requestFocus(); input.setSelection(input.length()); AndroidUtilities.showKeyboard(input);
                } else {
                    if (attached != null) { notice(tr("Сначала убери вложение.", "Remove the attachment first.")); return; }
                    imageMode = !imageMode;
                } save(); renderControls();
                if (currentConnection() == null || !TPOmni.chatSupportsModel(currentConnection(), modelId, imageMode)) pickModel();
            }
        }).show();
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
                answer.text = limit(text); if (liveText != null) liveText.setText(answer.text);
                notice("");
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
                    answer.error = tr("Ответ не получен. Проверь модель и подключение.", "No response. Check model and connection.")
                            + (error.isEmpty() ? "" : " HTTP " + error);
                }
                running = null; request = null; save(); notice(""); renderControls(); renderTurns();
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
            importing = true;
            notice(tr("Читаем выбранный файл…", "Reading selected file…"));
            TPAiClient.async(() -> importFile(uri), (value, err) -> {
                importing = false;
                if (!alive()) { if (value != null) { File f = local(value.optString("path")); if (f != null) f.delete(); } return; }
                if (err != null) {
                    notice(tr("Поддерживаются фото, PDF и текст. Лимит файла 8 МБ, текста 512 КБ.",
                              "Supports photos, PDF and text. Limit: 8 MB per file, 512 KB for text."));
                    return;
                }
                dropAttachment(); attached = value; notice(""); renderControls();
            });
        }
    }

    @Override public void onResume() {
        super.onResume();
        if (chooseConnection != null) renderControls();
    }

    @Override public void onFragmentDestroy() {
        if (request != null) stop();
        closed = true;
        ++revision;
        dropAttachment();
        super.onFragmentDestroy();
    }
}
