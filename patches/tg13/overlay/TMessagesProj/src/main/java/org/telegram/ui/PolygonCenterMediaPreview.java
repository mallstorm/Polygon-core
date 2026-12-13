package org.telegram.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.telegram.messenger.*;
import org.telegram.messenger.telepremium.TPStrings;
import org.telegram.messenger.telepremium.aicenter.*;
import org.telegram.messenger.telepremium.cloud.CloudImageDecoder;
import org.telegram.messenger.telepremium.media.TelePremiumPlayerMath;
import org.telegram.messenger.telepremium.theme.TelePremiumMediaTheme;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.VideoPlayer;

/** Playback and preview only. Never adds an item to the shared media queue or export storage. */
final class PolygonCenterMediaPreview {
    private static final ExecutorService POSTERS = Executors.newFixedThreadPool(2);
    private static final ExecutorService PLAYBACK = Executors.newSingleThreadExecutor();
    private PolygonCenterMediaPreview() {}

    static boolean photo(CenterData.Message m) { return "photo".equals(m.kind) || "image".equals(m.kind); }
    static boolean playable(CenterData.Message m) {
        return "video".equals(m.kind) || "round".equals(m.kind) || "audio".equals(m.kind)
                || "voice".equals(m.kind);
    }

    private static String t(String en, String ru) { return TPStrings.isRussian() ? ru : en; }

    static boolean allowed(CenterData.Message m, long epoch) {
        if (m.deleted || epoch != CenterIndex.generation()) return false;
        try { CenterMedia.checkIndexed(m); return true; }
        catch (Exception denied) { return false; }
    }

    private static TLRPC.Message original(CenterData.Message m, AtomicBoolean cancel) throws Exception {
        if (m.dialog == 0) return null;
        if (m.transport.isEmpty()) CenterSync.resolve(m, cancel);
        if (cancel.get()) throw new InterruptedException();
        CenterMedia.check(m);
        return CenterSync.original(m);
    }

    /** Source photo / video poster only, not a download of the original video. */
    static void bindPoster(BackupImageView poster, ImageView fallback, CenterData.Message m, BooleanSupplier current) {
        final long epoch = CenterIndex.generation();
        poster.getImageReceiver().setCurrentAccount(m.account);
        // Existing indexed messages normally carry transport. Use their standard Telegram thumb.
        // Old rows without transport retain the icon until the user explicitly opens the item.
        POSTERS.execute(() -> {
            ImageLocation location = null;
            TLRPC.Message source = null;
            Bitmap localPoster = null;
            try {
                if (allowed(m, epoch) && m.dialog != 0 && !m.transport.isEmpty()) {
                    CenterMedia.check(m);
                    source = CenterSync.original(m);
                    if (source != null && source.media instanceof TLRPC.TL_messageMediaPhoto) {
                        TLRPC.Photo photo = ((TLRPC.TL_messageMediaPhoto) source.media).photo;
                        TLRPC.PhotoSize size = photo == null ? null : FileLoader.getClosestPhotoSizeWithSize(photo.sizes, 240);
                        if (size != null) location = ImageLocation.getForPhoto(size, photo);
                    } else if (source != null && source.media instanceof TLRPC.TL_messageMediaDocument) {
                        TLRPC.Document doc = ((TLRPC.TL_messageMediaDocument) source.media).document;
                        TLRPC.PhotoSize size = doc == null ? null : FileLoader.getClosestPhotoSizeWithSize(doc.thumbs, 240);
                        if (size != null) location = ImageLocation.getForDocument(size, doc);
                    }
                }
                if (location == null && !m.localUri.isEmpty() && allowed(m, epoch)
                        && android.os.Build.VERSION.SDK_INT >= 29) {
                    Uri uri = Uri.parse(m.localUri);
                    if ("content".equals(uri.getScheme()))
                        localPoster = ApplicationLoader.applicationContext.getContentResolver()
                                .loadThumbnail(uri, new android.util.Size(320, 240), null);
                } else if (location == null && source != null && playable(m)
                        && android.os.Build.VERSION.SDK_INT >= 27) {
                    File cached = FileLoader.getInstance(m.account).getPathToMessage(source);
                    if (cached != null && cached.isFile()) {
                        android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
                        try {
                            mmr.setDataSource(cached.getAbsolutePath());
                            localPoster = mmr.getScaledFrameAtTime(0,
                                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 240);
                        } finally { mmr.release(); }
                    }
                }
            } catch (Exception ignored) {}
            final Bitmap bitmap = localPoster;
            final ImageLocation result = location;
            final TLRPC.Message parent = source;
            if (result != null || bitmap != null) AndroidUtilities.runOnUIThread(() -> {
                if (current.getAsBoolean() && allowed(m, epoch)) {
                    if (result != null)
                        poster.getImageReceiver().setImage(result, "160_130", null, null, null, 0, null, parent, 1);
                    else if (fallback.getDrawable() == null) fallback.setImageBitmap(bitmap);
                    else bitmap.recycle();
                } else if (bitmap != null) bitmap.recycle();
            });
        });
    }

    static Bitmap photoBitmap(CenterData.Message m, AtomicBoolean cancelled) throws Exception {
        File file;
        TLRPC.Message original = original(m, cancelled);
        if (original != null && original.media instanceof TLRPC.TL_messageMediaPhoto) {
            TLRPC.Photo photo = ((TLRPC.TL_messageMediaPhoto) original.media).photo;
            TLRPC.PhotoSize size = photo == null ? null : FileLoader.getClosestPhotoSizeWithSize(photo.sizes, 1280);
            if (size == null) throw new IOException("Photo unavailable");
            FileLoader loader = FileLoader.getInstance(m.account);
            file = loader.getPathToMessage(original);
            if (file == null || !file.isFile()) {
                file = loader.getPathToAttach(size, true);
                if (file == null) throw new IOException("Photo unavailable");
                if (!file.isFile()) {
                    loader.loadFile(ImageLocation.getForPhoto(size, photo), original, null, FileLoader.PRIORITY_NORMAL, 1);
                    final long deadline = android.os.SystemClock.elapsedRealtime() + 39000;
                    while (!file.isFile() || file.length() == 0) {
                        if (cancelled.get() || android.os.SystemClock.elapsedRealtime() > deadline)
                            throw new InterruptedException();
                        Thread.sleep(200);
                    }
                }
            }
        } else file = CenterMedia.file(m, cancelled);
        try {
            if (cancelled.get()) throw new InterruptedException();
            return CloudImageDecoder.decode(file, 4096, 16L * 1024 * 1024);
        } finally {
            // These sources return a Center-owned temporary copy; Telegram files are shared cache.
            if (ownsCopy(m)) deleteCopy(file);
        }
    }

    private static boolean ownsCopy(CenterData.Message m) {
        return !m.localUri.isEmpty() || !m.cloudNode.isEmpty();
    }

    private static void deleteCopy(File file) {
        if (file != null && file.exists() && !file.delete()) FileLog.d("Polygon preview temporary file could not be removed");
    }

    static AlertDialog play(Activity host, CenterData.Message message, long start, BooleanSupplier current) {
        return new Session(host, message, start, current).show();
    }

    private static final class Session implements VideoPlayer.VideoPlayerDelegate {
        final Activity host;
        final CenterData.Message message;
        final long epoch = CenterIndex.generation(), start;
        final BooleanSupplier current;
        final Handler main = new Handler(Looper.getMainLooper());
        final AtomicBoolean cancelled = new AtomicBoolean();
        final TelePremiumPlayerKit kit;
        final TelePremiumPlayerKit.Palette palette;
        final FrameLayout picture;
        final TextureView texture;
        final TextView status, time;
        final SeekBar seek;
        final ImageView toggle;
        AlertDialog dialog;
        VideoPlayer player;
        File temporary;
        boolean released, dragging, startPending = true, failed, ended;

        Session(Activity host, CenterData.Message message, long start, BooleanSupplier current) {
            this.host = host; this.message = message; this.current = current; this.start = Math.max(0, start);
            kit = new TelePremiumPlayerKit(host);
            palette = TelePremiumPlayerKit.Palette.video(TelePremiumMediaTheme.from(host));
            picture = new FrameLayout(host);
            picture.setBackgroundColor(Color.BLACK);
            texture = new TextureView(host);
            picture.addView(texture, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            status = kit.text(t("Opening…", "Открываю…"), 14, palette.text, false);
            status.setGravity(Gravity.CENTER);
            status.setPadding(dp(16), dp(12), dp(16), dp(12));
            status.setBackgroundColor(palette.scrim);
            picture.addView(status, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
            time = kit.text("0:00", 12, palette.muted, false);
            time.setPadding(dp(6), 0, dp(6), 0);
            seek = new SeekBar(host);
            seek.setMax(1000);
            seek.setEnabled(false);
            seek.setContentDescription(t("Playback position", "Позиция воспроизведения"));
            seek.setProgressTintList(ColorStateList.valueOf(palette.accent));
            seek.setThumbTintList(ColorStateList.valueOf(palette.accent));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onStartTrackingTouch(SeekBar s) { dragging = true; }
                public void onProgressChanged(SeekBar s, int progress, boolean byUser) {}
                public void onStopTrackingTouch(SeekBar s) {
                    dragging = false;
                    if (player != null && player.getDuration() > 0) {
                        ended = false;
                        player.seekTo(player.getDuration() * s.getProgress() / 1000, true);
                    }
                }
            });
            toggle = kit.iconButton(R.drawable.tp_ic_play, palette.text, 27, t("Play", "Воспроизвести"), v -> {
                if (!valid() || player == null || failed) return;
                if (ended) { ended = false; player.seekTo(0); }
                player.setPlayWhenReady(!player.getPlayWhenReady());
            });
            toggle.setEnabled(false);
        }

        AlertDialog show() {
            LinearLayout panel = new LinearLayout(host);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setBackgroundColor(palette.background);
            panel.addView(picture, new LinearLayout.LayoutParams(-1, dp(232)));
            LinearLayout controls = new LinearLayout(host);
            controls.setGravity(Gravity.CENTER_VERTICAL);
            controls.setPadding(dp(8), 0, dp(8), 0);
            controls.addView(toggle, new LinearLayout.LayoutParams(dp(48), dp(48)));
            controls.addView(seek, new LinearLayout.LayoutParams(0, dp(48), 1));
            controls.addView(time, new LinearLayout.LayoutParams(-2, dp(48)));
            panel.addView(controls, new LinearLayout.LayoutParams(-1, -2));
            dialog = new AlertDialog.Builder(host, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle(message.sourceTitle)
                    .setView(panel).setNegativeButton(t("Close", "Закрыть"), null).create();
            dialog.setOnDismissListener(d -> release());
            dialog.show();
            if (dialog.getWindow() != null && CenterIndex.settings().optBoolean("secure", false))
                dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            main.post(tick);
            fetch();
            return dialog;
        }

        private boolean valid() { return !released && current.getAsBoolean() && allowed(message, epoch); }

        private void fetch() {
            PLAYBACK.execute(() -> {
                Uri uri = null;
                File copy = null;
                try {
                    if (!allowed(message, epoch) || cancelled.get()) throw new SecurityException();
                    TLRPC.Message original = original(message, cancelled);
                    if (original != null && original.media instanceof TLRPC.TL_messageMediaDocument) {
                        TLRPC.Document d = ((TLRPC.TL_messageMediaDocument) original.media).document;
                        if (d == null) throw new IOException();
                        File existing = FileLoader.getInstance(message.account).getPathToMessage(original);
                        uri = existing != null && existing.isFile() && existing.length() >= d.size && existing.length() > 0
                                ? Uri.fromFile(existing) : FileStreamLoadOperation.prepareUri(message.account, d, original);
                    } else if (!message.localUri.isEmpty()) {
                        CenterMedia.check(message);
                        Uri local = Uri.parse(message.localUri);
                        if (!"content".equals(local.getScheme())) throw new SecurityException();
                        uri = local;
                    } else if (!message.cloudNode.isEmpty()) {
                        copy = CenterMedia.file(message, cancelled);
                        uri = Uri.fromFile(copy);
                    }
                } catch (Exception failure) { FileLog.e(failure); }
                final Uri result = uri;
                final File owned = copy;
                AndroidUtilities.runOnUIThread(() -> {
                    if (!valid() || dialog == null || !dialog.isShowing()) {
                        deleteCopy(owned);
                        return;
                    }
                    temporary = owned;
                    if (result == null) showError();
                    else startPlayer(result);
                });
            });
        }

        private void startPlayer(Uri uri) {
            try {
                player = new VideoPlayer(false, false);
                player.setDelegate(this);
                player.setTextureView(texture);
                player.preparePlayer(uri, "other", FileLoader.PRIORITY_HIGH, 0);
                player.setPlayWhenReady(true);
            } catch (Exception failure) {
                FileLog.e(failure);
                showError();
            }
        }

        private void showError() {
            if (released) return;
            failed = true;
            status.setText(t("Unable to play this media", "Не удалось воспроизвести файл"));
            status.setVisibility(View.VISIBLE);
            toggle.setEnabled(false);
            seek.setEnabled(false);
        }

        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!valid() || host.isFinishing()) {
                    if (dialog != null && dialog.isShowing()) dialog.dismiss();
                    else release();
                    return;
                }
                if (!failed && player != null && !dragging) {
                    long duration = player.getDuration();
                    if (duration > 0) {
                        seek.setEnabled(true);
                        long position = Math.max(0, player.getCurrentPosition());
                        seek.setProgress((int) Math.min(1000, position * 1000 / duration));
                        time.setText(TelePremiumPlayerMath.formatTime(position) + " / " + TelePremiumPlayerMath.formatTime(duration));
                    }
                }
                main.postDelayed(this, 350);
            }
        };

        private void release() {
            if (released) return;
            released = true;
            cancelled.set(true);
            main.removeCallbacksAndMessages(null);
            if (player != null) {
                VideoPlayer active = player;
                player = null;
                try { active.releasePlayer(false); } catch (Exception failure) { FileLog.e(failure); }
            }
            deleteCopy(temporary);
            temporary = null;
        }

        @Override public void onStateChanged(boolean playing, int state) {
            if (released || failed || player == null) return;
            if (state == Player.STATE_READY && startPending) {
                startPending = false;
                if (start > 0 && start < player.getDuration()) player.seekTo(start, true);
            }
            if (state == Player.STATE_ENDED && !ended) {
                ended = true;
                player.setPlayWhenReady(false);
            }
            toggle.setEnabled(state == Player.STATE_READY || state == Player.STATE_ENDED);
            boolean running = playing && !ended;
            kit.setIcon(toggle, running ? R.drawable.tp_ic_pause : R.drawable.tp_ic_play, palette.text);
            toggle.setContentDescription(running ? t("Pause", "Пауза") : t("Play", "Воспроизвести"));
            status.setText(t("Buffering…", "Буферизация…"));
            status.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
        }

        @Override public void onError(VideoPlayer p, Exception e) { showError(); }
        @Override public void onVideoSizeChanged(int width, int height, int rotation, float ratio) {
            if (released || width <= 0 || height <= 0) return;
            float aspect = width * Math.max(0.01f, ratio) / height;
            if (rotation == 90 || rotation == 270) aspect = 1 / aspect;
            final float target = aspect;
            picture.post(() -> {
                if (released || picture.getWidth() <= 0 || picture.getHeight() <= 0) return;
                int w = Math.min(picture.getWidth(), Math.round(picture.getHeight() * target));
                int h = Math.min(picture.getHeight(), Math.round(picture.getWidth() / target));
                texture.setLayoutParams(new FrameLayout.LayoutParams(Math.max(1, w), Math.max(1, h), Gravity.CENTER));
            });
        }
        @Override public void onRenderedFirstFrame() {}
        @Override public void onRenderedFirstFrame(AnalyticsListener.EventTime time) {}
        @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        @Override public boolean onSurfaceDestroyed(SurfaceTexture surface) { return false; }
        @Override public void onSeekStarted(AnalyticsListener.EventTime time) {}
        @Override public void onSeekFinished(AnalyticsListener.EventTime time) {}
    }

    private static int dp(float value) { return AndroidUtilities.dp(value); }
}
