package com.aiplayer.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToLongFunction;

final class PlayerHomeView extends ScrollView {
    static final int RECENT_VIDEO_DISPLAY_LIMIT = 2;
    static final int HORIZONTAL_INSET_DP = 16;
    private static final int SECTION_GAP_DP = 18;

    private final AppSettings settings;
    private final LinearLayout recent;
    private final LinearLayout recentHeader;
    private final LinearLayout taskSection;
    private final TextView recentEmpty;
    private final TextView taskTitle, taskDetail, taskBadge, taskRemaining;
    private final TextView taskSummary;
    private final ProgressBar taskProgress;
    private final ImageButton taskAction;
    private final ImageButton taskHistoryAction;
    private final Button videoHistoryAction;
    private final LinearLayout taskCard;
    private final ImageButton taskCancel;
    private final ImageButton taskStatusAction;

    private final Consumer<Uri> playRecent;
    private final BiConsumer<View, PlaybackSessionStore.RecentVideo> recentOptions;
    private final ExecutorService previews = Executors.newSingleThreadExecutor();
    private final ExecutorService durations = Executors.newFixedThreadPool(3);
    private final List<Future<?>> previewRequests = new ArrayList<>();
    private final List<Runnable> recentStatusUpdates = new ArrayList<>();
    private int previewGeneration;
    private boolean closed;

    PlayerHomeView(MainActivity context, AppSettings settings, Runnable open,
                   Consumer<Uri> playRecent, BiConsumer<View, PlaybackSessionStore.RecentVideo> recentOptions) {
        super(context);
        this.settings = settings;
        this.playRecent = playRecent;
        this.recentOptions = recentOptions;
        setVerticalScrollBarEnabled(false);
        LinearLayout content = column();
        content.setPadding(dp(HORIZONTAL_INSET_DP), dp(PlayerAppearance.GROUP_GAP_DP), dp(HORIZONTAL_INSET_DP), dp(HORIZONTAL_INSET_DP));
        int surface = PlayerAppearance.color(context, android.R.attr.colorBackgroundFloating);
        addOpenButton(content, open);

        recent = column();
        LinearLayout.LayoutParams section = new LinearLayout.LayoutParams(-1, -2);
        section.topMargin = dp(SECTION_GAP_DP);
        content.addView(recent, section);
        recentHeader = sectionHeader(recent, ui("home.recent"));
        videoHistoryAction = historyAction(recentHeader, ui("home.video_history"));

        recentEmpty = label(14, false);
        recentEmpty.setText(ui("home.recent_empty"));
        recent.addView(recentEmpty, new LinearLayout.LayoutParams(-1, -2));

        taskSection = column();
        LinearLayout.LayoutParams taskParams = new LinearLayout.LayoutParams(-1, -2);
        taskParams.topMargin = dp(SECTION_GAP_DP);
        content.addView(taskSection, taskParams);
        LinearLayout taskSectionHeader = sectionHeader(taskSection, ui("home.recent_tasks"));
        taskHistoryAction = taskIconButton(android.R.drawable.ic_menu_recent_history, PlayerAppearance.IconRole.VIDEO);
        taskHistoryAction.setScaleType(ImageView.ScaleType.FIT_CENTER);
        taskHistoryAction.setPadding(dp(12), dp(12), dp(12), dp(12));
        taskHistoryAction.setContentDescription(ui("home.task_history"));
        taskHistoryAction.setTooltipText(ui("home.task_history"));
        taskSectionHeader.addView(taskHistoryAction, new LinearLayout.LayoutParams(dp(48), dp(48)));

        taskCard = column();
        taskCard.setPadding(dp(12), dp(12), dp(12), dp(12));
        taskCard.setBackground(ripple(surface, dp(16)));
        taskSection.addView(taskCard, spaced());

        LinearLayout heading = new LinearLayout(context);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        taskCard.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        taskTitle = label(15, true);
        taskTitle.setPaddingRelative(0, 0, dp(8), 0);
        heading.addView(taskTitle, new LinearLayout.LayoutParams(0, -2, 1));
        taskBadge = label(12, true);
        taskBadge.setPadding(dp(8), dp(4), dp(8), dp(4));
        taskBadge.setMaxWidth(dp(144));
        heading.addView(taskBadge, new LinearLayout.LayoutParams(-2, -2));
        taskDetail = label(13, false);
        taskDetail.setMaxLines(2);
        taskDetail.setEllipsize(TextUtils.TruncateAt.END);
        taskCard.addView(taskDetail, spaced());
        taskProgress = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        int accent = context.getColor(R.color.primary_button_background);
        android.graphics.drawable.LayerDrawable track = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        shape(PlayerAppearance.color(context, R.attr.playerSelection), dp(3)),
                        new android.graphics.drawable.ScaleDrawable(shape(accent, dp(3)), Gravity.START, 1f, -1f)
                });
        track.setId(0, android.R.id.background);
        track.setId(1, android.R.id.progress);
        taskProgress.setProgressDrawable(track);
        taskProgress.setIndeterminateTintList(ColorStateList.valueOf(accent));
        LinearLayout.LayoutParams bar = spaced();
        bar.height = dp(6);
        taskCard.addView(taskProgress, bar);

        LinearLayout metrics = new LinearLayout(context);
        taskSummary = label(12, false);
        taskSummary.setMaxLines(2);
        taskSummary.setEllipsize(TextUtils.TruncateAt.END);
        metrics.addView(taskSummary, new LinearLayout.LayoutParams(0, -2, 1));
        taskRemaining = label(12, false);
        taskRemaining.setGravity(Gravity.END);
        metrics.addView(taskRemaining, new LinearLayout.LayoutParams(0, -2, 1));
        taskCard.addView(metrics, spaced());
        LinearLayout actions = new LinearLayout(context);
        actions.setGravity(Gravity.END);
        taskStatusAction = taskIconButton(R.drawable.ic_task_status, PlayerAppearance.IconRole.VIDEO);
        taskAction = taskIconButton(R.drawable.ic_home_play, PlayerAppearance.IconRole.VIDEO);
        taskCancel = PlayerAppearance.taskCancelButton(context);
        for (ImageButton button : new ImageButton[]{taskStatusAction, taskAction, taskCancel}) {
            actions.addView(button, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        taskCard.addView(actions, spaced());
        taskSection.setVisibility(GONE);
        addView(content, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_HORIZONTAL));
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        return params;
    }

    enum TaskState {
        RUNNING("task.processing", 0xFF1556AD, 0xFF99C4FF),
        INTERRUPTED("task.interrupted", 0xFF884800, 0xFFFFC477),
        STOPPED("task.stopped", 0xFF884800, 0xFFFFC477),
        FAILED("task.failed", 0xFFAF2025, 0xFFFFA8A8),
        DONE("task.completed", 0xFF146939, 0xFF88DFAD);

        final String key;
        final int light, dark;
        TaskState(String key, int light, int dark) {
            this.key = key;
            this.light = light;
            this.dark = dark;
        }
    }

    void setRemaining(String remaining) {
        taskRemaining.setText(remaining);
        taskRemaining.setVisibility(TextUtils.isEmpty(remaining) ? GONE : VISIBLE);
        ((View) taskSummary.getParent()).setVisibility(taskSummary.getVisibility() == GONE
                && taskRemaining.getVisibility() == GONE ? GONE : VISIBLE);
    }

    void bindTaskHistory(Runnable open) {
        taskHistoryAction.setOnClickListener(open == null ? null : view -> open.run());
        taskHistoryAction.setVisibility(open == null ? GONE : VISIBLE);
    }

    private ImageButton taskIconButton(int icon, PlayerAppearance.IconRole role) {
        Context context = getContext();
        ImageButton button = new ImageButton(context);
        button.setImageResource(icon);
        button.setImageTintList(role.tint(context));
        button.setScaleType(ImageView.ScaleType.CENTER);
        TypedValue background = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,
                background, true);
        button.setBackgroundResource(background.resourceId);
        button.setFocusable(true);
        button.setVisibility(GONE);
        return button;
    }

    private void bindIcon(ImageButton button, String label, Runnable action) {
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setOnClickListener(action == null ? null : view -> action.run());
        button.setVisibility(action == null ? GONE : VISIBLE);
    }

    void bindTask(String title, String detail, TaskState state, String summary, int completed, int total,
                  Runnable details, Runnable primary, Runnable cancel) {
        Runnable onClick = details != null ? details : primary;
        boolean hasHistory = taskHistoryAction.getVisibility() == VISIBLE;
        taskSection.setVisibility(title == null && !hasHistory ? GONE : VISIBLE);
        taskCard.setOnClickListener(onClick == null ? null : view -> onClick.run());
        taskCard.setClickable(onClick != null);
        taskCard.setFocusable(onClick != null);
        taskCard.setVisibility(title == null ? GONE : VISIBLE);
        LinearLayout content = (LinearLayout) taskSection.getParent();
        int position = title != null && state != TaskState.DONE ? 1 : 2;
        if (content.indexOfChild(taskSection) != position) {
            content.removeView(taskSection);
            content.addView(taskSection, position);
        }
        if (title == null) return;
        taskTitle.setText(title);
        taskDetail.setText(detail);
        taskDetail.setVisibility(TextUtils.isEmpty(detail) ? GONE : VISIBLE);
        int surface = PlayerAppearance.color(getContext(), android.R.attr.colorBackgroundFloating);
        int color = Color.luminance(surface) < 0.4f ? state.dark : state.light;
        taskBadge.setText(ui(state.key));
        taskBadge.setTextColor(color);
        taskBadge.setBackground(shape((color & 0x00FFFFFF) | 0x19000000, dp(12)));
        boolean running = state == TaskState.RUNNING;
        taskProgress.setVisibility(running || total > 0 ? VISIBLE : GONE);
        taskProgress.setIndeterminate(running && total <= 0);
        if (total > 0) {
            completed = Math.max(0, Math.min(total, completed));
            taskProgress.setMax(total);
            taskProgress.setProgress(completed);
            summary = TaskDetails.percent(completed, total) + "%" + (TextUtils.isEmpty(summary) ? "" : " · " + summary);
        }
        taskSummary.setText(summary);
        taskSummary.setVisibility(TextUtils.isEmpty(summary) ? GONE : VISIBLE);
        setRemaining(null);
        bindIcon(taskStatusAction, ui("task.details"), details);
        boolean retry = state == TaskState.FAILED || state == TaskState.STOPPED;
        taskAction.setImageResource(retry ? R.drawable.ic_control_refresh : R.drawable.ic_home_play);
        bindIcon(taskAction, ui(retry ? "common.retry" : state == TaskState.INTERRUPTED
                ? "task.resume_background" : "home.open"), primary);
        taskCancel.setImageResource(running ? R.drawable.ic_task_cancel : R.drawable.ic_file_info_close);
        bindIcon(taskCancel, ui(running ? "common.cancel_task" : "common.close"), cancel);
        ((View) taskCancel.getParent()).setVisibility(onClick == null && cancel == null ? GONE : VISIBLE);
    }

    void taskMenu(java.util.function.Consumer<View> open) {
        taskCancel.setImageResource(R.drawable.ic_control_more);
        bindIcon(taskCancel, ui("common.options"), () -> open.accept(taskCancel));
    }

    void bindRecent(List<PlaybackSessionStore.RecentVideo> videos, Runnable openHistory, ToLongFunction<Uri> position,
                    ToLongFunction<Uri> duration,
                    Function<Uri, RecentVideoStatus> savedStatus,
                    Function<Uri, RecentVideoStatus> activeStatus) {
        cancelPreviews();
        recentStatusUpdates.clear();
        recent.removeViews(2, recent.getChildCount() - 2);
        videoHistoryAction.setOnClickListener(openHistory == null ? null : view -> openHistory.run());
        videoHistoryAction.setVisibility(openHistory == null ? GONE : VISIBLE);
        recentHeader.setVisibility(videos.isEmpty() && openHistory == null ? GONE : VISIBLE);
        recentEmpty.setVisibility(videos.isEmpty() ? VISIBLE : GONE);
        int visibleCount = Math.min(videos.size(), RECENT_VIDEO_DISPLAY_LIMIT);
        for (int index = 0; index < visibleCount; index++) {
            PlaybackSessionStore.RecentVideo video = videos.get(index);
            addRecentCard(video, position.applyAsLong(video.uri), duration, savedStatus, activeStatus);
        }
    }

    private LinearLayout sectionHeader(LinearLayout section, String title) {
        LinearLayout header = new LinearLayout(getContext());
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = label(16, true);
        heading.setText(title);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        section.addView(header, new LinearLayout.LayoutParams(-1, -2));
        return header;
    }

    private Button historyAction(LinearLayout header, String description) {
        Button action = new Button(getContext());
        action.setAllCaps(false);
        action.setText(ui("home.history"));
        action.setContentDescription(description);
        action.setTextSize(settings.textSize(14));
        action.setTextColor(PlayerAppearance.color(getContext(), R.attr.playerButtonAccentInk));
        action.setBackground(ripple(Color.TRANSPARENT, dp(8)));
        action.setPaddingRelative(dp(8), 0, dp(8), 0);
        int touchSize = dp(PlayerAppearance.MIN_TOUCH_DP);
        action.setMinWidth(touchSize);
        action.setMinHeight(touchSize);
        action.setMinimumWidth(touchSize);
        action.setMinimumHeight(touchSize);
        action.setVisibility(GONE);
        header.addView(action, new LinearLayout.LayoutParams(-2, -2));
        return action;
    }

    void refreshRecentStatuses() {
        for (Runnable update : recentStatusUpdates) update.run();
    }

    private void addRecentCard(PlaybackSessionStore.RecentVideo video, long position,
                               ToLongFunction<Uri> duration,
                               Function<Uri, RecentVideoStatus> savedStatus,
                               Function<Uri, RecentVideoStatus> activeStatus) {
        Context context = getContext();
        int surface = PlayerAppearance.color(context, android.R.attr.colorBackgroundFloating);
        LinearLayout card = new LinearLayout(context);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(8), dp(12), dp(8));
        card.setMinimumHeight(dp(48));
        card.setBackground(ripple(surface, dp(14)));
        card.setFocusable(true);
        card.setOnClickListener(view -> playRecent.accept(video.uri));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.topMargin = dp(8);
        recent.addView(card, cardParams);
        ImageView thumbnail = new ImageView(context);
        thumbnail.setBackground(shape(PlayerAppearance.color(context, R.attr.playerSelection), dp(8)));
        thumbnail.setClipToOutline(true);
        thumbnail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout preview = column();
        card.addView(preview, new LinearLayout.LayoutParams(dp(88), -2));
        preview.addView(thumbnail, new LinearLayout.LayoutParams(-1, dp(50)));
        ProgressBar watched = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        watched.setProgressTintList(context.getColorStateList(R.color.primary_button_background));
        watched.setProgressBackgroundTintList(ColorStateList.valueOf(
                PlayerAppearance.color(context, R.attr.playerSelection)));
        watched.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        watched.setVisibility(INVISIBLE);
        preview.addView(watched, new LinearLayout.LayoutParams(-1, dp(3)));

        LinearLayout details = column();
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(0, -2, 1);
        detailsParams.setMarginStart(dp(12));
        detailsParams.setMarginEnd(dp(8));
        card.addView(details, detailsParams);
        TextView filename = label(14, true);
        filename.setSingleLine(true);
        filename.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        details.addView(filename, new LinearLayout.LayoutParams(-1, -2));
        TextView timestamp = label(12, false);
        timestamp.setSingleLine(true);
        timestamp.setEllipsize(TextUtils.TruncateAt.END);
        details.addView(timestamp, new LinearLayout.LayoutParams(-1, -2));
        TextView processing = label(12, false);
        processing.setSingleLine(true);
        processing.setEllipsize(TextUtils.TruncateAt.END);
        processing.setMinHeight(dp(16));
        processing.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        processing.setCompoundDrawablePadding(dp(4));
        details.addView(processing, new LinearLayout.LayoutParams(-1, -2));

        TextView actions = label(20, false);
        actions.setText("⋯");
        actions.setGravity(Gravity.CENTER);
        actions.setContentDescription(ui("home.recent_options"));
        actions.setFocusable(true);
        actions.setOnClickListener(anchor -> recentOptions.accept(anchor, video));
        card.addView(actions, new LinearLayout.LayoutParams(dp(48), dp(48)));
        details.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        String name = video.name != null ? video.name : PlaybackSessionStore.fallbackName(video.uri);
        filename.setText(recentTitle(name));
        timestamp.setText(playbackLabel(position, 0));
        int muted = processing.getCurrentTextColor();
        int warning = PlayerAppearance.color(context, R.attr.playerIconWarning);
        int error = PlayerAppearance.color(context, R.attr.playerButtonDangerInk);
        class StatusUpdate implements Runnable {
            RecentVideoStatus saved;
            PlayerAppearance.StatusIcon shownIcon;

            @Override public void run() {
                RecentVideoStatus status = activeStatus.apply(video.uri);
                if (status == null) status = saved;
                processing.setVisibility(status == null ? INVISIBLE : VISIBLE);
                String label = status == null ? "" : status.label((MainActivity) context);
                if (!TextUtils.equals(processing.getText(), label)) processing.setText(label);
                PlayerAppearance.StatusIcon icon = status == null ? null : status.icon;
                if (icon != shownIcon) {
                    if (icon == null) processing.setCompoundDrawablesRelative(null, null, null, null);
                    else icon.apply(processing);
                    shownIcon = icon;
                }
                int color = icon == PlayerAppearance.StatusIcon.ERROR ? error
                        : icon == PlayerAppearance.StatusIcon.WARNING ? warning : muted;
                if (processing.getCurrentTextColor() != color) processing.setTextColor(color);
                card.setContentDescription(ui("player.play_video") + " · " + filename.getText() + ", " + timestamp.getText()
                        + (status == null ? "" : ", " + label));
            }
        }
        StatusUpdate statusUpdate = new StatusUpdate();
        recentStatusUpdates.add(statusUpdate);
        statusUpdate.run();

        thumbnail.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        thumbnail.setImageResource(R.drawable.ic_control_library);
        thumbnail.setImageTintList(PlayerAppearance.IconRole.VIDEO.tint(context));
        int generation = previewGeneration;
        previewRequests.add(durations.submit(() -> {
            long durationMs = duration.applyAsLong(video.uri);
            if (durationMs <= 0) return;
            ((android.app.Activity) context).runOnUiThread(() -> {
                if (closed || generation != previewGeneration) return;
                timestamp.setText(playbackLabel(position, durationMs));
                if (position > 0) {
                    watched.setMax(1000);
                    watched.setProgress((int) Math.round(1000.0 * Math.min(position, durationMs) / durationMs));
                    watched.setVisibility(VISIBLE);
                }
                statusUpdate.run();
            });
        }));
        previewRequests.add(previews.submit(() -> {
            RecentVideoStatus saved = savedStatus.apply(video.uri);
            ((android.app.Activity) context).runOnUiThread(() -> {
                if (closed || generation != previewGeneration) return;
                statusUpdate.saved = saved;
                statusUpdate.run();
            });
        }));
        previewRequests.add(previews.submit(() -> {
            String resolvedName = video.name == null
                    ? PlaybackSessionStore.displayName(context, video.uri, null) : null;
            Bitmap frame = readFrame(video.uri);
            ((android.app.Activity) context).runOnUiThread(() -> {
                if (closed || generation != previewGeneration) return;
                if (resolvedName != null) {
                    filename.setText(recentTitle(resolvedName));
                    statusUpdate.run();
                }
                if (frame != null) {
                    thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    thumbnail.setImageTintList(null);
                    thumbnail.setImageBitmap(frame);
                }
            });
        }));
    }

    private String playbackLabel(long position, long duration) {
        String total = duration > 0 ? SavedVideosDialog.formatPosition(duration) : "";
        if (PlaybackSessionStore.isAtEnd(position, duration)) return ui("player.finished") + " · " + total;
        if (position <= 0) return total.isEmpty() ? ui("player.not_played") : total;
        String resume = ((MainActivity) getContext()).ui("player.resume_at", "time",
                SavedVideosDialog.formatPosition(position));
        return total.isEmpty() ? resume : resume + " · " + total;
    }

    private static String recentTitle(String name) {
        return TextUtils.isEmpty(name) ? "Video" : name.replaceAll("\\s+", " ");
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        View content = getChildAt(0);
        content.getLayoutParams().width = Math.min(MeasureSpec.getSize(widthSpec), dp(540));
        super.onMeasure(widthSpec, heightSpec);
    }

    private void cancelPreviews() {
        previewGeneration++;
        for (Future<?> request : previewRequests) request.cancel(true);
        previewRequests.clear();
    }

    private Bitmap readFrame(Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(getContext(), uri);
            if (Build.VERSION.SDK_INT >= 27) {
                return retriever.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 176, 100);
            }
            Bitmap frame = retriever.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) return null;
            Bitmap preview = android.media.ThumbnailUtils.extractThumbnail(frame, 176, 100,
                    android.media.ThumbnailUtils.OPTIONS_RECYCLE_INPUT);
            return preview;
        } catch (RuntimeException ignored) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (IOException | RuntimeException ignored) {
                // The thumbnail remains usable if releasing metadata fails.
            }
        }
    }

    void close() {
        closed = true;
        cancelPreviews();
        previews.shutdownNow();
        durations.shutdownNow();
    }

    private void addOpenButton(LinearLayout parent, Runnable open) {
        Button button = new Button(getContext());
        button.setAllCaps(false);
        String text = ui("home.open");
        PlayerAppearance.styleHomeOpenButton(button, settings);
        button.setTextSize(settings.textSize(16));
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(dp(52));
        button.setMinHeight(dp(52));
        button.setPaddingRelative(dp(16), dp(8), dp(16), dp(8));
        Context context = button.getContext();
        int icon = R.drawable.ic_control_open;
        PlayerAppearance.IconRole iconRole = PlayerAppearance.iconRole(icon);
        android.graphics.drawable.Drawable drawable = context.getDrawable(icon).mutate();
        drawable.setTintList(PlayerAppearance.primaryIconTint(context, iconRole, settings));
        drawable.setBounds(0, 0, drawable.getIntrinsicWidth(), drawable.getIntrinsicHeight());
        android.text.SpannableString content = new android.text.SpannableString("\uFFFC\u00a0\u00a0" + text);
        content.setSpan(new android.text.style.ImageSpan(drawable, android.text.style.ImageSpan.ALIGN_CENTER),
                0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(content);
        button.setContentDescription(text);
        button.setOnClickListener(view -> open.run());
        parent.addView(button, new LinearLayout.LayoutParams(-1, -2));
    }

    private String ui(String key) {
        return ((MainActivity) getContext()).ui(key);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private TextView label(int size, boolean bold) {
        TextView text = new TextView(getContext());
        text.setTextSize(settings.textSize(size));
        text.setTextColor(PlayerAppearance.color(getContext(), bold
                ? android.R.attr.textColorPrimary : android.R.attr.textColorSecondary));
        if (bold) text.setTypeface(null, Typeface.BOLD);
        return text;
    }

    static RippleDrawable ripple(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x307f7f7f),
                shape(fill, radius), shape(Color.WHITE, radius));
    }

    private static GradientDrawable shape(int fill, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(radius);
        return background;
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
