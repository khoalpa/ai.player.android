package com.aiplayer.android;

import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.BooleanSupplier;

final class TelegramProfileView {
    private TelegramProfileView() {}

    static void load(MainActivity activity, TdJsonTelegramSessionClient client, LinearLayout profile,
                     TextView avatar, AppSettings settings, BooleanSupplier current, Runnable retry) {
        profile.removeAllViews();
        avatar.setVisibility(View.GONE);
        TextView loading = activity.taskDetailText(profile);
        loading.setText(activity.ui("telegram.profile_loading"));
        client.accountProfile(account -> {
            if (!current.getAsBoolean() || loading.getParent() != profile) return;
            profile.removeAllViews();
            if (account == null) {
                activity.taskDetailText(profile).setText(activity.ui("telegram.profile_failed"));
                activity.compactButton(profile, activity.ui("common.retry"), retry);
                return;
            }
            String name = account.name.trim();
            String username = account.username.trim();
            avatar.setText(TelegramProfileLabel.initial(name, username));
            avatar.setVisibility(View.VISIBLE);
            TextView displayName = activity.taskDetailText(profile);
            displayName.setTextSize(settings.textSize(18));
            displayName.setTypeface(null, Typeface.BOLD);
            String handle = username.isEmpty() ? "" : activity.getString(R.string.telegram_handle, username);
            displayName.setText(!name.isEmpty() ? name : handle.isEmpty() ? activity.ui("settings.telegram") : handle);
            if (!name.isEmpty() && !handle.isEmpty()) activity.taskDetailText(profile).setText(handle);
        });
    }
}