package com.aiplayer.android;

import android.text.TextUtils;
import android.view.Gravity;
import android.widget.FrameLayout;

import androidx.appcompat.widget.AppCompatTextView;
import androidx.media3.common.Player;

import java.util.Locale;
import java.util.Objects;

final class PlaybackLanguageLabel extends AppCompatTextView {
    private final MainActivity activity;
    private String source;
    private String target;
    private String fullLabel;
    private String compactLabel;

    PlaybackLanguageLabel(MainActivity activity, AppSettings settings) {
        super(activity);
        this.activity = activity;
        setGravity(Gravity.CENTER);
        setTextSize(settings.textSize(12));
        setSingleLine();
        setEllipsize(TextUtils.TruncateAt.END);
        setTextDirection(TEXT_DIRECTION_LTR);
        setTextColor(android.graphics.Color.WHITE);
        setBackgroundColor(0xB3000000);
        setPaddingRelative(activity.dp(8), activity.dp(4), activity.dp(8), activity.dp(4));
        setVisibility(GONE);
    }

    FrameLayout.LayoutParams overlayLayout() {
        FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        int margin = activity.dp(8);
        layout.setMargins(margin, margin, margin, 0);
        return layout;
    }

    void updateVisibility(Player player, boolean hasVideo, boolean waitingToPlay) {
        boolean show = hasVideo && !waitingToPlay
                && (!player.getPlayWhenReady() || player.getPlaybackState() == Player.STATE_ENDED);
        setVisibility(show ? VISIBLE : GONE);
    }

    void setLanguages(String source, String target) {
        if (Objects.equals(this.source, source) && Objects.equals(this.target, target)) return;
        this.source = source;
        this.target = target;
        source = VoskModelStore.speechLanguage(source);
        String sourceName = "auto".equals(source) ? activity.ui("common.auto") : activity.languageName(source);
        String targetName = activity.languageName(target);
        fullLabel = sourceName + " \u2192 " + targetName;
        compactLabel = ("auto".equals(source) ? sourceName : code(source)) + " \u2192 " + code(target);
        setContentDescription(activity.ui("player.language_pair", "source", sourceName, "target", targetName));
        requestLayout();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (fullLabel != null) {
            int width = MeasureSpec.getSize(widthSpec) - getCompoundPaddingLeft() - getCompoundPaddingRight();
            String label = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED
                    || getPaint().measureText(fullLabel) <= width ? fullLabel : compactLabel;
            if (!TextUtils.equals(getText(), label)) setText(label);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    private static String code(String language) {
        return language.toUpperCase(Locale.ROOT);
    }
}
