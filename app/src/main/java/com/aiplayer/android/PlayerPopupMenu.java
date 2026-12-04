package com.aiplayer.android;

import android.content.Context;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListPopupWindow;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

final class PlayerPopupMenu {
    private final View anchor;
    private final AppSettings settings;
    private final Menu menu;

    PlayerPopupMenu(View anchor, AppSettings settings) {
        this.anchor = anchor;
        this.settings = settings;
        menu = new PopupMenu(anchor.getContext(), anchor).getMenu();
    }

    MenuItem add(CharSequence title) {
        return add(0, title);
    }

    MenuItem add(int group, CharSequence title) {
        return menu.add(group, menu.size() + 1, 0, title);
    }

    void show() {
        List<MenuItem> items = new ArrayList<>();
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (item.isVisible()) items.add(item);
        }
        if (items.isEmpty()) return;

        Context context = anchor.getContext();
        ListPopupWindow popup = new ListPopupWindow(context);
        popup.setAnchorView(anchor);
        popup.setDropDownGravity(Gravity.END);
        popup.setModal(true);
        popup.setBackgroundDrawable(PlayerAppearance.popupBackground(context));
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public MenuItem getItem(int position) { return items.get(position); }
            @Override public long getItemId(int position) { return getItem(position).getItemId(); }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int position) { return getItem(position).isEnabled(); }

            @Override public View getView(int position, View recycled, ViewGroup parent) {
                MenuItem item = getItem(position);
                LinearLayout row = new LinearLayout(context);
                row.setOrientation(LinearLayout.VERTICAL);
                if (position > 0 && item.getGroupId() != getItem(position - 1).getGroupId()) {
                    View divider = new View(context);
                    divider.setBackgroundColor(PlayerAppearance.color(context, android.R.attr.colorControlNormal));
                    divider.setAlpha(0.3f);
                    row.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
                }
                TextView label = new TextView(context);
                label.setText(item.getTitle());
                label.setTextSize(settings.textSize(16));
                label.setTextColor(PlayerAppearance.color(context, android.R.attr.textColorPrimary));
                label.setEnabled(item.isEnabled());
                if (!item.isEnabled()) label.setAlpha(0.5f);
                label.setGravity(Gravity.CENTER_VERTICAL);
                label.setMinHeight(dp(PlayerAppearance.MIN_TOUCH_DP));
                label.setPaddingRelative(dp(16), dp(8), dp(16), dp(8));
                label.setCompoundDrawablePadding(dp(12));
                android.graphics.drawable.Drawable icon = item.getIcon();
                if (icon != null) icon.setBounds(0, 0, dp(20), dp(20));
                label.setCompoundDrawablesRelative(icon, null, null, null);
                row.addView(label, new LinearLayout.LayoutParams(-1, -2));
                return row;
            }
        };
        int availableWidth = anchor.getRootView().getWidth() - dp(24);
        int maxWidth = availableWidth > 0 ? Math.min(dp(320), availableWidth) : dp(320);
        int width = Math.min(dp(192), maxWidth);
        int widthSpec = View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST);
        for (int i = 0; i < items.size(); i++) {
            View row = adapter.getView(i, null, null);
            row.measure(widthSpec, View.MeasureSpec.UNSPECIFIED);
            width = Math.max(width, row.getMeasuredWidth());
        }
        popup.setContentWidth(width);
        popup.setAdapter(adapter);
        popup.setOnItemClickListener((parent, view, position, id) -> {
            popup.dismiss();
            menu.performIdentifierAction((int) id, 0);
        });
        View.OnAttachStateChangeListener anchorListener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}

            @Override public void onViewDetachedFromWindow(View view) {
                popup.dismiss();
            }
        };
        anchor.addOnAttachStateChangeListener(anchorListener);
        popup.setOnDismissListener(() -> anchor.removeOnAttachStateChangeListener(anchorListener));
        popup.show();
    }

    private int dp(int value) {
        return Math.round(value * anchor.getResources().getDisplayMetrics().density);
    }
}
