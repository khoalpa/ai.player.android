package com.aiplayer.android;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

final class ModelListRow extends LinearLayout {
    final LinearLayout details;
    final TextView description;

    ModelListRow(MainActivity activity, AppSettings settings, String name, String summary, boolean preferred) {
        super(activity);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(activity.dp(64));
        setPadding(activity.dp(8), activity.dp(4), 0, activity.dp(4));
        details = activity.column();
        details.setGravity(Gravity.CENTER_VERTICAL);
        details.setMinimumHeight(activity.dp(48));
        addView(details, new LayoutParams(0, -2, 1));
        TextView title = new TextView(activity);
        title.setText(name);
        title.setTextSize(settings.textSize(16));
        title.setTypeface(null, Typeface.BOLD);
        details.addView(title);
        description = new TextView(activity);
        description.setText(summary);
        description.setTextSize(settings.textSize(13));
        description.setTextColor(PlayerAppearance.color(activity, android.R.attr.textColorSecondary));
        description.setCompoundDrawablePadding(activity.dp(4));
        details.addView(description);
        if (summary.isEmpty()) description.setVisibility(GONE);
        if (preferred) {
            TextView chip = new TextView(activity);
            chip.setText(activity.ui("models.badge"));
            chip.setTextSize(settings.textSize(12));
            int accent = PlayerAppearance.color(activity, android.R.attr.colorAccent);
            GradientDrawable shape = new GradientDrawable();
            shape.setColor((accent & 0xffffff) | 0x26000000);
            shape.setCornerRadius(activity.dp(14));
            chip.setBackground(shape);
            chip.setGravity(Gravity.CENTER);
            chip.setMaxWidth(activity.dp(110));
            chip.setPadding(activity.dp(8), activity.dp(3), activity.dp(8), activity.dp(3));
            addView(chip);
        }
    }

    void progress(int percent) {
        ProgressBar bar = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(percent < 0);
        if (percent >= 0) {
            bar.setProgress(percent);
            String value = percent + "%";
            if (!description.getText().toString().contains(value)) description.append(" · " + value);
        }
        details.addView(bar, new LayoutParams(-1, -2));
    }
}
