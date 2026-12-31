package com.aiplayer.android;

import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.ui.DefaultTimeBar;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.TimeBar;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

@OptIn(markerClass = UnstableApi.class)
@SuppressLint("ViewConstructor")
final class OnlinePlayerView extends FrameLayout implements Player.Listener {
    private final MainActivity activity;
    private final Player player;
    private final AppSettings settings;
    private final StreamingCaptions captions;
    final PlayerView video;
    private final View chrome;
    private final LinearLayout transport;
    private final LinearLayout timeline;
    private final DefaultTimeBar bar;
    private final TextView position;
    private final TextView duration;
    private final TextView live;
    private final TextView playingStatus;
    private final TextView sourceTitle;
    private final ImageButton rewind;
    private final ImageButton play;
    private final ImageButton forward;
    private final ImageButton fullscreen;
    private final View topBar;
    private final LinearLayout feedback;
    private final TextView message;
    private final ProgressBar loading;
    private final Button retry;
    private final Map<String, Runnable> actions = new HashMap<>();
    private final Runnable hide = () -> {
        if (!hasFocus()) setControlsVisible(false);
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updatePosition();
            postDelayed(this, 250);
        }
    };
    private boolean scrubbing;
    private boolean menuOpen;
    private boolean connecting;
    private String failure;

    OnlinePlayerView(MainActivity activity, Player player, StreamingCaptions captions, AppSettings settings,
                     Runnable back, Consumer<OnlinePlayerView> toggleFullscreen) {
        super(activity);
        this.activity = activity;
        this.player = player;
        this.settings = settings;
        this.captions = captions;
        setBackgroundColor(Color.BLACK);
        video = new PlayerView(activity);
        video.setUseController(false);
        addView(video, new LayoutParams(-1, -1));
        video.setPlayer(player);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        setOnClickListener(view -> {
            if (chromeVisible() && player.isPlaying() && !menuOpen && !scrubbing) {
                removeCallbacks(hide);
                setControlsVisible(false);
            }
            else reveal();
        });

        FrameLayout overlay = new FrameLayout(activity);
        chrome = overlay;
        addView(overlay, new LayoutParams(-1, -1));

        LinearLayout top = row();
        topBar = top;
        ImageButton backButton = icon(R.drawable.ic_navigation_back, "common.back", back);
        ImageButton more = icon(R.drawable.ic_control_settings, "player.stream_options", () -> {});
        more.setOnClickListener(this::showMenu);
        top.addView(backButton, rowSize(48, 48, 0));
        FrameLayout statusSlot = new FrameLayout(activity);
        LinearLayout.LayoutParams statusSpace = new LinearLayout.LayoutParams(0, -2, 1);
        statusSpace.setMarginStart(dp(8));
        statusSpace.setMarginEnd(dp(8));
        LinearLayout sourceHeader = column();
        sourceHeader.setGravity(Gravity.CENTER);
        sourceTitle = text();
        sourceTitle.setSingleLine();
        sourceTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sourceHeader.addView(sourceTitle, new LinearLayout.LayoutParams(-1, -2));
        playingStatus = playingLabel();
        sourceHeader.addView(playingStatus, new LinearLayout.LayoutParams(-2, -2));
        statusSlot.addView(sourceHeader, new LayoutParams(-1, -2, Gravity.CENTER));
        top.addView(statusSlot, statusSpace);
        overlay.addView(top, band(Gravity.TOP));
        PlaybackLanguageLabel languageLabel = captions.languageLabel();
        addView(languageLabel, languageLabel.overlayLayout());
        top.addOnLayoutChangeListener((view, left, topEdge, right, bottomEdge,
                oldLeft, oldTop, oldRight, oldBottom) -> positionLanguageLabel());

        transport = row();
        rewind = icon(R.drawable.ic_player_rewind, "player.stream_rewind",
                () -> seekBy(-10_000));
        play = icon(R.drawable.ic_home_play, "player.play_action", this::togglePlay);
        forward = icon(R.drawable.ic_player_forward, "player.stream_forward",
                () -> seekBy(10_000));
        transport.addView(rewind, rowSize(48, 48, 0));
        transport.addView(play, rowSize(64, 64, 16));
        transport.addView(forward, rowSize(48, 48, 16));
        transport.setGravity(Gravity.CENTER);

        LinearLayout bottom = column();
        bottom.setBackgroundColor(0x99000000);
        timeline = row();
        position = text();
        duration = text();
        bar = new DefaultTimeBar(activity, null);
        int white = Color.WHITE;
        bar.setPlayedColor(white);
        bar.setScrubberColor(white);
        bar.setBufferedColor(0x99FFFFFF);
        bar.setUnplayedColor(0x55FFFFFF);
        timeline.addView(bar, new LinearLayout.LayoutParams(-1, dp(32)));
        bottom.addView(transport, new LinearLayout.LayoutParams(-1, -2));
        bottom.addView(timeline, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout timeAndOptions = row();
        timeAndOptions.addView(position);
        timeAndOptions.addView(duration, rowSize(-2, -2, 8));
        live = text();
        live.setText(activity.ui("player.stream_live"));
        timeAndOptions.addView(live);
        timeAndOptions.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
        fullscreen = icon(R.drawable.ic_player_fullscreen_enter,
                "player.stream_fullscreen", () -> toggleFullscreen.accept(this));
        PlayerAppearance.stylePlaybackOption(fullscreen, settings);
        PlayerAppearance.stylePlaybackOption(more, settings);
        timeAndOptions.addView(fullscreen, rowSize(48, 48, 0));
        timeAndOptions.addView(more, rowSize(48, 48, 8));
        timeAndOptions.setPaddingRelative(0, 0, dp(8), 0);
        bottom.addView(timeAndOptions, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout modes = row();
        addMode(modes, captions.subtitleControl(), 0);
        addMode(modes, captions.voiceControl(), 8);
        modes.addView(icon(R.drawable.ic_control_transcript, "transcript.open", captions::showTranscript),
                rowSize(48, 48, 8));
        bottom.addView(modes, new LinearLayout.LayoutParams(-1, -2));
        overlay.addView(bottom, band(Gravity.BOTTOM));

        feedback = column();
        feedback.setGravity(Gravity.CENTER);
        feedback.setPadding(dp(12), dp(4), dp(12), dp(4));
        feedback.setBackgroundColor(0x99000000);
        loading = new ProgressBar(activity);
        loading.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
        feedback.addView(loading, new LinearLayout.LayoutParams(dp(24), dp(24)));
        message = text();
        message.setGravity(Gravity.CENTER);
        LinearLayout notice = row();
        notice.addView(message, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout preload = row();
        preload.addView(icon(R.drawable.ic_home_play, "player.stream_play_now", captions::playWithoutPreload),
                rowSize(48, 48, 4));
        preload.addView(icon(R.drawable.ic_control_cancel, "player.buffer_cancel_wait", back),
                rowSize(48, 48, 4));
        notice.addView(preload, new LinearLayout.LayoutParams(-2, -2));
        preload.setKeepScreenOn(true); // Applies only while the caption wait is visible.
        captions.setPreloadControls(preload);
        feedback.addView(notice, new LinearLayout.LayoutParams(-1, -2));
        retry = new Button(activity);
        retry.setText(activity.ui("common.retry"));
        feedback.addView(retry);

        feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addView(feedback, band(Gravity.CENTER));

        bar.addListener(new TimeBar.OnScrubListener() {
            @Override public void onScrubStart(@NonNull TimeBar timeBar, long time) {
                scrubbing = true;
                reveal();
                position.setText(elapsed(time));
            }

            @Override public void onScrubMove(@NonNull TimeBar timeBar, long time) {
                position.setText(elapsed(time));
            }

            @Override public void onScrubStop(@NonNull TimeBar timeBar, long time, boolean canceled) {
                scrubbing = false;
                if (!canceled && canSeek()) player.seekTo(time);
                updatePosition();
                reveal();
            }
        });
        action("player.processing", captions::showProcessing);
        player.addListener(this);
        connecting();
    }

    void action(String key, Runnable action) {
        if (action == null) actions.remove(key);
        else actions.put(key, action);
    }

    void sourceInfo(String title, String source, String address) {
        sourceTitle.setText(title);
        sourceTitle.setTooltipText(activity.ui("player.stream_source_info"));
        sourceTitle.setOnClickListener(view -> {
            reveal();
            var dialog = new PlayerAppearance.DialogBuilder(activity, settings)
                    .setTitle(activity.ui("player.stream_source_info"))
                    .setMessage(source + "\n" + address)
                    .setPositiveButton(activity.ui("common.close"), null).create();
            dialog.setOnDismissListener(ignored -> reveal());
            PlayerAppearance.showDialog(dialog, settings);
        });
    }

    void connecting() {
        connecting = true;
        failure = null;
        retry.setOnClickListener(null);
        updateControls();
        reveal();
    }

    void failed(String reason, Runnable retryAction) {
        connecting = false;
        failure = reason;
        retry.setOnClickListener(retryAction == null ? null : view -> retryAction.run());
        updateControls();
        reveal();
    }

    void setFullscreen(boolean enabled) {
        fullscreen.setImageResource(enabled ? R.drawable.ic_player_fullscreen_exit
                : R.drawable.ic_player_fullscreen_enter);
        fullscreen.setContentDescription(activity.ui(enabled ? "player.stream_exit_fullscreen"
                : "player.stream_fullscreen"));
        fullscreen.setTooltipText(fullscreen.getContentDescription());
        reveal();
    }

    void reveal() {
        setControlsVisible(true);
        scheduleHide();
    }

    Runnable moveTo(FrameLayout destination) {
        var parent = (ViewGroup) getParent();
        int index = parent.indexOfChild(this);
        var params = getLayoutParams();
        View placeholder = new View(activity);
        parent.removeView(this);
        parent.addView(placeholder, index, params);
        destination.addView(this, new LayoutParams(-1, -1));
        setFullscreen(true);
        return () -> {
            destination.removeView(this);
            parent.removeView(placeholder);
            parent.addView(this, index, params);
            setFullscreen(false);
        };
    }

    void release() {
        removeCallbacks(tick);
        removeCallbacks(hide);
        player.removeListener(this);
        video.setPlayer(null);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && chromeVisible()) scheduleHide();
        return super.dispatchTouchEvent(event);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        post(tick);
        reveal();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        removeCallbacks(hide);
        super.onDetachedFromWindow();
    }

    @Override public void onEvents(@NonNull Player source, @NonNull Player.Events events) {
        if (player.getPlaybackState() == Player.STATE_READY) connecting = false;
        setKeepScreenOn(VideoPlayback.isActive(player));
        updateControls();
        if (!player.isPlaying()) reveal();
        else if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) scheduleHide();
    }

    private void updateControls() {
        captions.updateLanguageVisibility();
        boolean busy = failure == null && (connecting || player.getPlaybackState() == Player.STATE_BUFFERING);
        boolean seekable = canSeek() && !connecting && failure == null;
        timeline.setVisibility(seekable ? VISIBLE : GONE);
        position.setVisibility(seekable ? VISIBLE : GONE);
        duration.setVisibility(seekable ? VISIBLE : GONE);
        live.setVisibility(player.isCurrentMediaItemLive() ? VISIBLE : GONE);
        playingStatus.setVisibility(!busy && failure == null && player.isPlaying() ? VISIBLE : GONE);
        ((LinearLayout.LayoutParams) play.getLayoutParams()).setMarginStart(seekable ? dp(16) : 0);
        rewind.setVisibility(seekable ? VISIBLE : GONE);
        forward.setVisibility(seekable ? VISIBLE : GONE);
        boolean playing = VideoPlayback.isRequested(player) && player.getPlaybackState() != Player.STATE_ENDED;
        play.setImageResource(playing ? R.drawable.ic_player_pause
                : R.drawable.ic_home_play);
        play.setContentDescription(activity.ui(playing ? "player.stream_pause" : "player.play_action"));
        transport.setVisibility(busy || failure != null ? GONE : VISIBLE);
        play.setEnabled(player.getCurrentMediaItem() != null && failure == null);
        feedback.setVisibility(busy || failure != null ? VISIBLE : GONE);
        loading.setVisibility(busy ? VISIBLE : GONE);
        updateCaptionClearance();
        String label = busy ? activity.ui("player.connecting") : failure;
        if (!TextUtils.equals(message.getText(), label)) message.setText(label);
        retry.setVisibility(failure != null && retry.hasOnClickListeners() ? VISIBLE : GONE);
        updatePosition();
    }

    private void updatePosition() {
        if (!canSeek() || scrubbing) return;
        bar.setDuration(player.getDuration());
        bar.setPosition(player.getCurrentPosition());
        bar.setBufferedPosition(player.getBufferedPosition());
        position.setText(elapsed(player.getCurrentPosition()));
        duration.setText(elapsed(player.getDuration()));
    }

    private boolean canSeek() {
        return player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                && player.isCurrentMediaItemSeekable() && player.getDuration() != C.TIME_UNSET
                && player.getDuration() > 0;
    }

    private void seekBy(long offset) {
        if (canSeek()) player.seekTo(Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + offset)));
    }

    private void togglePlay() {
        if (player.getPlaybackState() == Player.STATE_ENDED) {
            if (canSeek()) player.seekTo(0);
            else if (player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)) player.seekToDefaultPosition();
            player.play();
        } else if (VideoPlayback.isRequested(player)) {
            player.pause();
        } else {
            player.play();
        }
    }

    private void showMenu(View anchor) {
        menuOpen = true;
        reveal();
        PopupMenu popup = new PopupMenu(activity, anchor);
        for (String key : java.util.List.of("player.processing", "player.rotate", "player.quality",
                "player.download_video", "export.title", "telegram.share_video")) {
            Runnable action = actions.get(key);
            if (action == null) continue;
            popup.getMenu().add(activity.ui(key)).setOnMenuItemClickListener(item -> {
                action.run();
                return true;
            });
        }
        popup.setOnDismissListener(ignored -> {
            menuOpen = false;
            reveal();
        });
        popup.show();
    }

    private boolean chromeVisible() {
        return chrome.getVisibility() == VISIBLE;
    }

    private void setControlsVisible(boolean visible) {
        chrome.setVisibility(visible ? VISIBLE : GONE);
        positionLanguageLabel();
        updateCaptionClearance();
    }

    private void positionLanguageLabel() {
        captions.languageLabel().setTranslationY(chromeVisible() ? topBar.getHeight() : 0);
    }

    private void updateCaptionClearance() {
        int seekHeight = timeline.getVisibility() == VISIBLE ? 32 : 0;
        int transportHeight = transport.getVisibility() == VISIBLE ? 64 : 0;
        captions.setOverlayClearance(dp(chromeVisible() ? 104 + seekHeight + transportHeight : 16));
    }

    private void addMode(LinearLayout row, View control, int gap) {
        LinearLayout.LayoutParams params = rowSize(-2, 48, gap);
        params.width = 0;
        params.weight = 2;
        row.addView(control, params);

    }

    private void scheduleHide() {
        removeCallbacks(hide);
        var accessibility = activity.getSystemService(android.view.accessibility.AccessibilityManager.class);
        if (player.isPlaying() && failure == null && !scrubbing && !menuOpen
                && (accessibility == null || !accessibility.isTouchExplorationEnabled())) postDelayed(hide, 3_000);
    }

    private ImageButton icon(int drawable, String label, Runnable action) {
        ImageButton button = new ImageButton(activity);
        button.setImageResource(drawable);
        button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        button.setContentDescription(activity.ui(label));
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(10), dp(10), dp(10), dp(10));
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(0xB3000000);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), background, null));
        button.setOnClickListener(view -> {
            reveal();
            action.run();
        });
        return button;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView playingLabel() {
        TextView label = text();
        String description = activity.ui("player.stream_playing");
        label.setText(description);
        label.setContentDescription(description);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPaddingRelative(dp(8), dp(4), dp(8), dp(4));

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(0xFF6EE7A0);
        dot.setBounds(0, 0, dp(6), dp(6));
        label.setCompoundDrawablesRelative(dot, null, null, null);
        label.setCompoundDrawablePadding(dp(6));

        GradientDrawable background = new GradientDrawable();
        background.setColor(0xB3000000);
        background.setCornerRadius(dp(16));
        label.setBackground(background);
        return label;
    }

    private TextView text() {
        TextView text = new TextView(activity);
        text.setTextColor(Color.WHITE);
        text.setTextSize(12);
        return text;
    }

    private LayoutParams band(int gravity) {
        LayoutParams params = new LayoutParams(-1, -2, gravity);
        params.setMarginStart(dp(16));
        params.setMarginEnd(dp(16));
        params.topMargin = dp(4);
        params.bottomMargin = dp(4);
        return params;
    }

    private LinearLayout.LayoutParams rowSize(int width, int height, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width < 0 ? width : dp(width), dp(height));
        params.setMarginStart(dp(gap));
        return params;
    }

    private int dp(int value) {
        return WebVideoDialogLayout.dp(activity, value);
    }

    private static String elapsed(long millis) {
        return DateUtils.formatElapsedTime(Math.max(0, millis) / 1_000);
    }
}
