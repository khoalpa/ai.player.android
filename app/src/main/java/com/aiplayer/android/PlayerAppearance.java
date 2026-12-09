package com.aiplayer.android;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.Resources;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class PlayerAppearance {
    static final int HORIZONTAL_INSET_DP = 20;
    static final int MIN_TOUCH_DP = 48;
    static final int CONTROL_GAP_DP = 8;
    static final int GROUP_GAP_DP = 16;

    static void spaceControls(LinearLayout group) {
        if (group.getDividerDrawable() != null) return;
        int gap = Math.round(CONTROL_GAP_DP * group.getResources().getDisplayMetrics().density);
        GradientDrawable divider = new GradientDrawable();
        divider.setColor(Color.TRANSPARENT);
        divider.setSize(gap, gap);
        group.setDividerDrawable(divider);
        group.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
    }

    enum ButtonRole {
        PRIMARY, SECONDARY, UTILITY, ACCENT, DANGER, CONFIRM_DELETE, VIDEO
    }

    enum IconRole {
        ACCENT(R.attr.playerButtonAccentInk),
        VIDEO(R.attr.playerIconVideo),
        TRANSCRIPT(R.attr.playerIconTranscript),
        MODEL(R.attr.playerIconModel),
        NEUTRAL(R.attr.playerIconNeutral),
        WARNING(R.attr.playerIconWarning),
        DELETE(R.attr.playerIconDelete);

        private final int colorAttribute;

        IconRole(int colorAttribute) {
            this.colorAttribute = colorAttribute;
        }

        int color(Context context) {
            return PlayerAppearance.color(context, colorAttribute);
        }

        ColorStateList tint(Context context) {
            return this == NEUTRAL ? controlIconTint(context) : iconTint(context, color(context));
        }
    }

    static IconRole iconRole(int icon) {
        if (icon == R.drawable.ic_control_open || icon == R.drawable.ic_control_library
                || icon == R.drawable.ic_control_telegram || icon == R.drawable.ic_home_play
                || icon == R.drawable.ic_control_improve_source) {
            return IconRole.VIDEO;
        }
        if (icon == R.drawable.ic_control_captions || icon == R.drawable.ic_control_transcript
                || icon == R.drawable.ic_control_generate || icon == R.drawable.ic_control_translate
                || icon == R.drawable.ic_control_follow || icon == R.drawable.ic_control_improve_translation) {
            return IconRole.TRANSCRIPT;
        }
        if (icon == R.drawable.ic_control_download) return IconRole.MODEL;
        if (icon == R.drawable.ic_review_numbers || icon == R.drawable.ic_review_hearing
                || icon == R.drawable.ic_control_follow_translation) {
            return IconRole.WARNING;
        }
        if (icon == R.drawable.ic_control_delete) return IconRole.DELETE;
        return IconRole.NEUTRAL;
    }

    private static ColorStateList iconTint(Context context, int enabledColor) {
        return new ColorStateList(new int[][]{DISABLED, DEFAULT},
                new int[]{color(context, R.attr.playerButtonDisabledInk), enabledColor});
    }

    static ImageButton taskCancelButton(Context context) {
        ImageButton button = new ImageButton(context);
        button.setImageResource(R.drawable.ic_task_cancel);
        button.setImageTintList(IconRole.DELETE.tint(context));
        button.setScaleType(ImageView.ScaleType.CENTER);
        styleTaskCancel(button);
        return button;
    }

    static void styleTaskCancel(View button) {
        Context context = button.getContext();
        int touchSize = Math.round(MIN_TOUCH_DP * context.getResources().getDisplayMetrics().density);
        TypedValue background = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,
                background, true);
        button.setBackgroundResource(background.resourceId);
        button.setPadding(0, 0, 0, 0);
        button.setMinimumWidth(touchSize);
        button.setMinimumHeight(touchSize);
        button.setFocusable(true);
        CharSequence label = context instanceof MainActivity
                ? ((MainActivity) context).ui("common.cancel_task") : context.getText(R.string.cancel_task);
        button.setContentDescription(label);
        button.setTooltipText(label);
    }

    static void styleDialogTaskCancel(Button button) {
        styleTaskCancel(button);
        button.setBackgroundTintList(null);
        button.setText(null);
        button.setMinWidth(button.getMinimumWidth());
        setLeadingIcon(button, R.drawable.ic_task_cancel, IconRole.DELETE.tint(button.getContext()), 0);
        int padding = (button.getMinimumWidth() - button.getCompoundDrawablesRelative()[0].getIntrinsicWidth()) / 2;
        button.setPaddingRelative(padding, 0, padding, 0);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) button.getLayoutParams();
        params.width = button.getMinimumWidth();
        params.weight = 0;
        button.setLayoutParams(params);
    }

    static ColorStateList primaryIconTint(Context context, IconRole role, AppSettings settings) {
        if (!settings.hasRaisedControls()) {
            return role == IconRole.VIDEO || role == IconRole.TRANSCRIPT
                    ? role.tint(context) : iconTint(context, color(context, R.attr.playerButtonAccentInk));
        }
        int attribute;
        switch (role) {
            case VIDEO:
                attribute = R.attr.playerIconVideoOnPrimary;
                break;
            case TRANSCRIPT:
                attribute = R.attr.playerIconTranscriptOnPrimary;
                break;
            default:
                attribute = R.attr.playerAccentText;
                break;
        }
        return iconTint(context, color(context, attribute));
    }

    static void setLeadingIcon(Button button, int icon, ColorStateList tint, int trailingIcon) {
        Context context = button.getContext();
        button.setCompoundDrawableTintList(tint);
        Drawable leading = context.getDrawable(icon).mutate();
        Drawable trailing = null;
        if (trailingIcon != 0) {
            trailing = context.getDrawable(trailingIcon).mutate();
            trailing.setColorFilter(new PorterDuffColorFilter(
                    IconRole.NEUTRAL.color(context), PorterDuff.Mode.SRC_IN));
        }
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(leading, null, trailing, null);
    }

    enum StatusIcon {
        NEUTRAL(R.drawable.ic_control_info, R.attr.playerIconNeutral),
        WORKING(R.drawable.ic_status_working, R.attr.playerButtonAccentInk),
        SUCCESS(R.drawable.ic_status_success, R.attr.playerIconSuccess),
        WARNING(R.drawable.ic_status_warning, R.attr.playerIconWarning),
        ERROR(R.drawable.ic_status_error, R.attr.playerButtonDangerInk);

        private final int drawable;
        private final int colorAttribute;

        StatusIcon(int drawable, int colorAttribute) {
            this.drawable = drawable;
            this.colorAttribute = colorAttribute;
        }

        void apply(android.widget.TextView label) {
            Context context = label.getContext();
            android.graphics.drawable.Drawable icon = context.getDrawable(drawable).mutate();
            int size = Math.round(16 * context.getResources().getDisplayMetrics().density);
            icon.setBounds(0, 0, size, size);
            icon.setTint(color(context, colorAttribute));
            label.setCompoundDrawablesRelative(icon, null, null, null);
        }
    }

    private static final int[] DISABLED = {-android.R.attr.state_enabled};
    private static final int[] CHECKED = {android.R.attr.state_checked};
    private static final int[] SELECTED = {android.R.attr.state_selected};
    private static final int[] DEFAULT = {};

    private PlayerAppearance() {}

    static Resources.Theme theme(Context context, boolean light) {
        Resources.Theme theme = context.getResources().newTheme();
        theme.applyStyle(light ? R.style.AppThemeLight : R.style.AppTheme, true);
        return theme;
    }

    static Drawable popupBackground(Context context) {
        GradientDrawable background = (GradientDrawable) context
                .getDrawable(R.drawable.player_menu_background).mutate();
        background.setColor(color(context, android.R.attr.colorBackgroundFloating));
        return background;
    }

    static int color(Context context, int attribute) {
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(attribute, value, true);
        return value.resourceId == 0 ? value.data
                : context.getColorStateList(value.resourceId).getDefaultColor();
    }

    static void styleSurface(View view, int fill, boolean raised) {
        float density = view.getResources().getDisplayMetrics().density;
        view.setBackground(surface(fill, raised, density));
        view.setElevation(raised ? 3 * density : 0);
    }

    static ImageButton addPageHeader(LinearLayout page, AppSettings settings, String title, Runnable onBack) {
        return addPageHeader(page, settings, title, onBack, null, null);
    }

    static ImageButton addPageHeader(LinearLayout page, AppSettings settings, String title, Runnable onBack,
                                     java.util.function.Consumer<TextView> configureHeading, View trailingAction) {
        Context context = page.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int touchSize = Math.round(MIN_TOUCH_DP * density);
        int titlePadding = Math.round(12 * density);
        LinearLayout header = new LinearLayout(context);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        ImageButton back = new ImageButton(context);
        back.setImageResource(R.drawable.ic_navigation_back);
        back.setImageTintList(controlIconTint(context));
        back.setScaleType(ImageView.ScaleType.CENTER);
        back.setContentDescription(context instanceof MainActivity
                ? ((MainActivity) context).ui("common.back") : context.getText(R.string.navigation_back));
        TypedValue selectableBackground = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                selectableBackground, true);
        back.setBackgroundResource(selectableBackground.resourceId);
        back.setPadding(0, 0, 0, 0);
        back.setFocusable(true);
        back.setPadding(0, 0, 0, 0);
        back.setOnClickListener(view -> onBack.run());
        header.addView(back, new LinearLayout.LayoutParams(touchSize, touchSize));

        android.widget.TextView heading = new android.widget.TextView(context);
        heading.setText(title);
        heading.setTextSize(settings.textSize(22));
        heading.setPadding(titlePadding, 0, titlePadding, 0);
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        if (configureHeading != null) configureHeading.accept(heading);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        if (trailingAction != null) {
            header.addView(trailingAction, new LinearLayout.LayoutParams(touchSize, touchSize));
        }
        page.addView(header, new LinearLayout.LayoutParams(-1, -2));
        return back;
    }

    static void styleButton(Button button, boolean primary, AppSettings settings) {
        styleButton(button, primary ? ButtonRole.PRIMARY : ButtonRole.SECONDARY, settings);
    }

    static void styleButton(Button button, ButtonRole role, AppSettings settings) {
        styleButton(button, role, settings, settings.buttonStyle);
    }

    static void styleHomeOpenButton(Button button, AppSettings settings) {
        styleButton(button, ButtonRole.PRIMARY, settings);
        if (settings.buttonStyle == AppSettings.BUTTON_FLAT) {
            int accent = color(button.getContext(), R.attr.playerButtonAccentInk);
            int stroke = (accent & 0x00ffffff) | 0x99000000;
            float density = button.getResources().getDisplayMetrics().density;
            button.setBackground(outlinedSurface(stroke, density));
        }
    }

    static void styleButton(Button button, ButtonRole role, AppSettings settings, int style) {
        styleButton(button, role, settings, style, style == AppSettings.BUTTON_RAISED);
    }

    static void styleFilledButton(Button button, ButtonRole role, AppSettings settings) {
        styleButton(button, role, settings, AppSettings.BUTTON_RAISED, false);
    }

    private static void styleButton(Button button, ButtonRole role, AppSettings settings,
                                    int style, boolean raised) {
        Context context = button.getContext();
        int target = Math.round(MIN_TOUCH_DP * context.getResources().getDisplayMetrics().density);
        button.setMinimumHeight(Math.max(target, button.getMinimumHeight()));
        button.setMinHeight(target);
        button.setMinimumWidth(Math.max(target, button.getMinimumWidth()));
        button.setMinWidth(target);
        int normal = color(context, android.R.attr.textColorPrimary);
        int active = color(context, R.attr.playerButtonAccentInk);
        boolean outlined = style == AppSettings.BUTTON_OUTLINED;
        boolean flat = style == AppSettings.BUTTON_FLAT;
        int ink;
        switch (role) {
            case PRIMARY:
                ink = outlined || flat ? active : color(context, R.attr.playerAccentText);
                break;
            case ACCENT:
                ink = active;
                break;
            case DANGER:
            case CONFIRM_DELETE:
                ink = dangerInk(context);
                break;
            default:
                ink = normal;
                break;
        }
        ColorStateList colors = new ColorStateList(new int[][]{DISABLED, CHECKED, SELECTED, DEFAULT},
                new int[]{color(context, R.attr.playerButtonDisabledInk), active, active, ink});
        int outline = role == ButtonRole.DANGER || role == ButtonRole.CONFIRM_DELETE
                || role == ButtonRole.PRIMARY || role == ButtonRole.ACCENT ? ink : IconRole.NEUTRAL.color(context);
        styleButtonBackground(button, role, raised, flat, outlined ? outline : null);
        button.setTextColor(colors);
        button.setCompoundDrawableTintList(usesNeutralIcon(role) ? controlIconTint(context) : colors);
        if (button instanceof android.widget.CompoundButton) {
            ((android.widget.CompoundButton) button).setButtonTintList(controlIconTint(context));
        }
        button.setTextSize(settings.textSize(14));
    }

    private static boolean usesNeutralIcon(ButtonRole role) {
        return role == ButtonRole.SECONDARY || role == ButtonRole.UTILITY;
    }

    static ColorStateList controlIconTint(Context context) {
        return context.getColorStateList(R.color.control_icon_foreground);
    }

    private static int dangerInk(Context context) {
        return color(context, R.attr.playerButtonDangerInk);
    }

    static CharSequence dangerLabel(Context context, String label) {
        android.text.SpannableString text = new android.text.SpannableString(label);
        text.setSpan(new android.text.style.ForegroundColorSpan(dangerInk(context)), 0, text.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    static void styleVideoControl(View view, AppSettings settings) {
        styleButtonBackground(view, ButtonRole.VIDEO, settings.hasRaisedControls(),
                settings.buttonStyle == AppSettings.BUTTON_FLAT, null);
        if (view instanceof android.widget.ImageButton) {
            ((ImageButton) view).setImageTintList(mediaIconTint());
        }
    }

    static ColorStateList mediaIconTint() {
        // Media overlays use a dark scrim in both themes, independent of the surrounding UI.
        return new ColorStateList(new int[][]{DISABLED, DEFAULT},
                new int[]{0xFFBDBDBD, Color.WHITE});
    }

    static void stylePlaybackOption(ImageButton button, AppSettings settings) {
        styleVideoControl(button, settings);
        button.setForeground(null);
        button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int inset = Math.round(12 * button.getResources().getDisplayMetrics().density);
        button.setPadding(inset, inset, inset, inset);
    }

    private static void styleButtonBackground(View view, ButtonRole role, boolean raised,
                                              boolean flat, Integer outline) {
        Context context = view.getContext();
        float density = view.getResources().getDisplayMetrics().density;
        int selected = color(context, R.attr.playerSelection);
        int fill;
        switch (role) {
            case PRIMARY:
                fill = color(context, android.R.attr.colorAccent);
                break;
            case SECONDARY:
                fill = color(context, R.attr.playerButtonSurface);
                break;
            case ACCENT:
                fill = selected;
                break;
            case CONFIRM_DELETE:
                fill = color(context, R.attr.playerButtonDanger);
                break;
            case VIDEO:
                fill = 0xb3000000;
                break;
            default:
                fill = Color.TRANSPARENT;
                break;
        }
        boolean filled = fill != Color.TRANSPARENT;
        StateListDrawable states = new StateListDrawable();
        if (flat) {
            states.addState(DEFAULT, surface(Color.TRANSPARENT, false, density));
        } else if (outline != null) {
            int active = color(context, R.attr.playerButtonAccentInk);
            states.addState(DISABLED, outlinedSurface(color(context, R.attr.playerButtonDisabledInk), density));
            states.addState(CHECKED, outlinedSurface(active, density));
            states.addState(SELECTED, outlinedSurface(active, density));
            states.addState(DEFAULT, outlinedSurface(outline, density));
        } else {
            states.addState(DISABLED, surface(filled ? (role == ButtonRole.VIDEO ? 0x66000000
                    : color(context, R.attr.playerButtonDisabled)) : Color.TRANSPARENT, false, density));
            states.addState(CHECKED, surface(selected, raised, density));
            states.addState(SELECTED, surface(selected, raised, density));
            states.addState(DEFAULT, surface(fill, raised && filled, density));
        }
        view.setBackgroundTintList(null);
        view.setBackground(states);
        view.setStateListAnimator(null);
        // Keep the raised treatment inside the rounded background in tightly packed rows.
        view.setElevation(0);
        view.setTranslationZ(0);
    }

    static void styleControlSurface(android.view.View view, boolean raised) {
        Context context = view.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int fill = color(context, android.R.attr.colorBackgroundFloating);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, surface(fill, false, density));
        states.addState(new int[]{android.R.attr.state_selected},
                surface(color(context, R.attr.playerSelection), raised, density));
        states.addState(new int[0], surface(fill, raised, density));
        view.setBackgroundTintList(null);
        view.setBackground(states);
        view.setElevation(raised ? 3 * density : 0);
    }

    static AlertDialog showDialog(AlertDialog dialog, AppSettings settings) {
        return showDialog(dialog, settings, ButtonRole.PRIMARY, ButtonRole.SECONDARY);
    }

    private static AlertDialog showDialog(AlertDialog dialog, AppSettings settings,
                                          ButtonRole positive, ButtonRole neutral) {
        dialog.show();
        int titleId = dialog.getContext().getResources().getIdentifier("alertTitle", "id", "android");
        View title = titleId == 0 ? null : dialog.findViewById(titleId);
        if (title instanceof TextView) {
            TextView heading = (TextView) title;
            heading.setSingleLine(false);
            heading.setTextSize(settings.textSize(20));
            heading.setTextColor(color(dialog.getContext(), android.R.attr.textColorPrimary));
        }
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) message.setTextSize(settings.textSize(16));
        int[] roles = {AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_POSITIVE};
        for (int role : roles) {
            Button button = dialog.getButton(role);
            if (button == null || button.getVisibility() != View.VISIBLE) continue;
            styleButton(button, role == AlertDialog.BUTTON_POSITIVE ? positive
                    : role == AlertDialog.BUTTON_NEUTRAL ? neutral : ButtonRole.SECONDARY, settings);
            button.setAllCaps(false);
            button.setSingleLine(false);
            float density = button.getResources().getDisplayMetrics().density;
            int padding = Math.round(CONTROL_GAP_DP * density);
            button.setPadding(padding, padding, padding, padding);
            if (button.getParent() instanceof LinearLayout) {
                LinearLayout bar = (LinearLayout) button.getParent();
                int inset = Math.round(HORIZONTAL_INSET_DP * density);
                bar.setPaddingRelative(inset, padding,
                        inset, bar.getPaddingBottom());
                spaceControls(bar);
                for (int i = 0; i < bar.getChildCount(); i++) {
                    View child = bar.getChildAt(i);
                    if (!(child instanceof Button)) {
                        child.setVisibility(View.GONE);
                    } else if (child.getVisibility() == View.VISIBLE) {
                        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                        child.setLayoutParams(params);
                    }
                }
            }
        }
        return dialog;
    }

    static final class DialogBuilder extends AlertDialog.Builder {
        private final AppSettings settings;
        private ButtonRole positive = ButtonRole.PRIMARY;
        private ButtonRole neutral = ButtonRole.SECONDARY;

        DialogBuilder(Context context, AppSettings settings) {
            super(context);
            this.settings = settings;
            getContext().getTheme().applyStyle(R.style.PlayerDialogRows, true);
        }

        @Override public AlertDialog.Builder setItems(CharSequence[] items,
                                                      DialogInterface.OnClickListener listener) {
            return super.setItems(sizeChoices(items), listener);
        }

        @Override public AlertDialog.Builder setSingleChoiceItems(CharSequence[] items, int checked,
                                                                  DialogInterface.OnClickListener listener) {
            return super.setSingleChoiceItems(sizeChoices(items), checked, listener);
        }

        @Override public AlertDialog.Builder setMultiChoiceItems(CharSequence[] items, boolean[] checked,
                                                                 DialogInterface.OnMultiChoiceClickListener listener) {
            return super.setMultiChoiceItems(sizeChoices(items), checked, listener);
        }

        private CharSequence[] sizeChoices(CharSequence[] items) {
            if (items == null) return null;
            int pixels = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                    settings.textSize(16), getContext().getResources().getDisplayMetrics()));
            CharSequence[] labels = new CharSequence[items.length];
            for (int i = 0; i < items.length; i++) {
                if (items[i] == null || items[i].length() == 0) {
                    labels[i] = items[i];
                    continue;
                }
                SpannableString label = new SpannableString(items[i]);
                label.setSpan(new AbsoluteSizeSpan(pixels), 0, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                labels[i] = label;
            }
            return labels;
        }

        DialogBuilder positiveRole(ButtonRole role) {
            positive = role;
            return this;
        }

        DialogBuilder destructiveNeutral() {
            neutral = ButtonRole.DANGER;
            return this;
        }

        @Override public AlertDialog show() {
            return showDialog(create(), settings, positive, neutral);
        }
    }

    private static RippleDrawable surface(int fill, boolean raised, float density) {
        int highlight = Color.argb(Color.alpha(fill), (Color.red(fill) * 9 + 255) / 10,
                (Color.green(fill) * 9 + 255) / 10, (Color.blue(fill) * 9 + 255) / 10);
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{raised ? highlight : fill, fill});
        return ripple(shape, density);
    }

    private static RippleDrawable outlinedSurface(int stroke, float density) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.TRANSPARENT);
        shape.setStroke(Math.max(1, Math.round(density)), stroke);
        return ripple(shape, density);
    }

    private static RippleDrawable ripple(GradientDrawable shape, float density) {
        shape.setCornerRadius(12 * density);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(12 * density);
        return new RippleDrawable(ColorStateList.valueOf(0x337c9bd0), shape, mask);
    }
}
