package com.aiplayer.android;

import android.app.AlertDialog;
import androidx.appcompat.content.res.AppCompatResources;
import android.app.Dialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.SpannableString;
import android.text.style.URLSpan;
import android.view.Gravity;
import android.view.View;
import android.view.Window;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.json.JSONArray;
import org.json.JSONObject;

final class TelegramContentScreen {
    private static final int HISTORY_LIMIT = 25;
    private static final long NEARBY_TRANSLATION_DELAY_MS = 350;
    private final MainActivity activity;
    private final AppSettings settings;
    private final SavedVideoStore store;
    private final Supplier<TelegramSessionClient> session;
    private final Runnable login;
    private final Consumer<VideoSourceResolver.Source> download;
    private final SharedPreferences history;
    private final TelegramReadingHistory readingHistory;
    private String readingAccount;
    private TelegramReadingHistory.Position resumedPosition;
    private Runnable readingBack;
    private Runnable refreshReadingHistory;
    private String speechPost;
    private String speechKey = "";
    private int savedSentence;
    private final TelegramPostTranslation postTranslation;
    private CueSpeech postSpeech;
    private boolean speechInitialized;
    private PostTranslationControls readingPost;
    private List<String> sentences = java.util.Collections.emptyList();
    private int sentenceIndex;
    private boolean reading;
    private final ExecutorService network = Executors.newFixedThreadPool(3);
    private final List<Future<?>> jobs = new ArrayList<>();
    private Dialog dialog;
    private Dialog imageViewer;
    private AlertDialog postLanguageDialog;
    private Runnable pendingPostLoad;
    private Runnable pendingPublicSearch;
    private PublicSearchScreen activeSearch;
    private PublicSearchScreen returnSearch;
    private TextView contentHeading;
    private final TelegramRecognition asr;
    private TextView asrLabel;
    private View asrDot;
    private android.widget.ProgressBar asrSpinner;
    private boolean asrPaused;
    private final Runnable checkAsrTransfer = this::renderAsr;
    private TextView modelLabel;
    private View modelDot;
    private android.widget.ProgressBar modelSpinner;
    private M2mModelStore channelModel;
    private boolean preloadPaused;
    private final Runnable installStatus = this::refreshInstallStatus;
    private Runnable pendingChannelLoad;
    private ScrollView contentScroll;
    private String currentAddress;
    private int pendingScroll = -1;
    private String pendingPost;
    private int pendingPostOffset;
    private final Map<String, View> postCards = new LinkedHashMap<>();
    private final Map<View, PostTranslationControls> translationControls = new LinkedHashMap<>();
    private final java.util.Deque<PostTranslationControls> nearbyTranslations = new java.util.ArrayDeque<>(2);
    private final Runnable selectNearbyTranslations = this::selectNearbyTranslations;
    private int scrollDirection = 1;
    private int requestedTranslations;

    private PostTranslationControls prefetchingPost;
    private TelegramPostTranslation.Job prefetchingTranslation;
    private final java.util.Set<String> detectingPostLanguages = new java.util.HashSet<>();
    private final java.util.Set<String> translatedPosts = new java.util.HashSet<>();
    private final java.util.Set<String> expandedPosts = new java.util.HashSet<>();
    private Consumer<TelegramLink> openPostLink;
    private Runnable loadNearEnd;
    private final java.util.Map<View, Runnable> pendingPreviews = new java.util.LinkedHashMap<>();
    private final Map<View, Runnable> activePreviews = new java.util.LinkedHashMap<>();

    private final TelegramPreviewWindow previewWindow = new TelegramPreviewWindow();

    private void loadNearbyPreviews(ScrollView scroll, boolean layoutChanged) {
        if (scroll != contentScroll || !previewWindow.shouldScan(
                scroll.getScrollY(), scroll.getHeight(), layoutChanged)) return;
        Rect bounds = new Rect();
        jobs.removeIf(Future::isDone);
        var active = activePreviews.entrySet().iterator();
        while (active.hasNext()) {
            var entry = active.next();
            View preview = entry.getKey();
            if (!preview.isAttachedToWindow()) {
                active.remove();
                continue;
            }
            preview.getDrawingRect(bounds);
            scroll.offsetDescendantRectToMyCoords(preview, bounds);
            if (previewWindow.shouldEvict(bounds.top, bounds.bottom)) {
                entry.getValue().run();
                active.remove();
            }
        }
        var iterator = pendingPreviews.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            View preview = entry.getKey();
            if (!preview.isAttachedToWindow()) {
                iterator.remove();
                continue;
            }
            preview.getDrawingRect(bounds);
            scroll.offsetDescendantRectToMyCoords(preview, bounds);
            if (previewWindow.shouldLoad(bounds.top, bounds.bottom)) {
                Runnable load = entry.getValue();
                iterator.remove();
                load.run();
            }
        }
    }

    private void autoPage(LinearLayout posts, int request, Runnable next) {
        ScrollView scroll = contentScroll;
        loadNearEnd = () -> {
            if (!valid(request) || contentScroll != scroll || !posts.isAttachedToWindow()
                    || pendingPost != null || posts.isLayoutRequested()) return;
            int remaining = postBounds(scroll, posts).bottom - scroll.getScrollY() - scroll.getHeight();
            if (TelegramPostPagination.nearEnd(remaining, scroll.getHeight())) next.run();
        };
    }
    private InlinePlayback playback;
    private final java.util.Map<String, Long> playbackPositions = new java.util.HashMap<>();
    private final java.util.Map<String, String> unavailableEmbeds = new java.util.HashMap<>();
    private String draft = "";
    private int generation;

    TelegramContentScreen(MainActivity activity, AppSettings settings, SavedVideoStore store,
                          Supplier<TelegramSessionClient> session, Runnable login,
                          Consumer<VideoSourceResolver.Source> download) {
        this.activity = activity;
        this.settings = settings;
        this.store = store;
        this.session = session;
        this.login = login;
        this.download = download;
        history = activity.getSharedPreferences("telegram_link_history", Context.MODE_PRIVATE);
        readingHistory = new TelegramReadingHistory(history, HISTORY_LIMIT);
        postTranslation = new TelegramPostTranslation(activity, activity.offlineModels());
        asr = new TelegramRecognition(activity, this::asrChanged);
    }

    void share(CharSequence text) {
        List<String> links = TelegramLink.extract(text);
        if (links.size() == 1) {
            open(links.get(0), this::input);
        } else if (links.isEmpty()) {
            Toast.makeText(activity, activity.ui("telegram.shared_no_link"), Toast.LENGTH_SHORT).show();
        } else {
            dismiss();
            dialog = new PlayerAppearance.DialogBuilder(activity, settings)
                    .setTitle(activity.ui("telegram.choose_link"))
                    .setItems(links.toArray(new String[0]), (d, which) -> open(links.get(which), this::input))
                    .setNegativeButton(activity.ui("common.close"), null).show();
        }
    }

    void openAddress(String address) {
        open(address, this::input);
    }

    Bundle saveState() {
        if (dialog == null || !dialog.isShowing()) return null;
        Bundle state = new Bundle();
        state.putString("draft", draft);
        if (dialog instanceof OpenSourceSheet) {
            state.putBoolean("linkInput", true);
            return state;
        }
        if (activeSearch != null) {
            state.putBundle("search", activeSearch.save(true));
            return state;
        }
        if (currentAddress == null || contentScroll == null) return null;
        if (returnSearch != null) state.putBundle("search", returnSearch.save(false));
        state.putString("address", currentAddress);
        state.putInt("scroll", pendingScroll >= 0 ? pendingScroll : contentScroll.getScrollY());
        if (pendingPost != null) {
            state.putString("post", pendingPost);
            state.putInt("postOffset", pendingPostOffset);
        } else {
            int y = contentScroll.getScrollY();
            for (Map.Entry<String, View> entry : postCards.entrySet()) {
                View card = entry.getValue();
                if (!card.isAttachedToWindow() || card.getHeight() == 0) continue;
                Rect bounds = postBounds(contentScroll, card);
                if (bounds.bottom <= y || bounds.top >= y + contentScroll.getHeight()) continue;
                state.putString("post", entry.getKey());
                state.putInt("postOffset", y - bounds.top);
                break;
            }
        }
        state.putStringArrayList("translated", new ArrayList<>(translatedPosts));
        state.putStringArrayList("expanded", new ArrayList<>(expandedPosts));
        state.putString("speechPost", speechPost);
        state.putString("speechKey", speechKey);
        state.putInt("speechSentence", savedSentence);
        return state;
    }

    void restoreState(Bundle state) {
        draft = state.getString("draft", "");
        String address = state.getString("address");
        Bundle searchState = state.getBundle("search");
        PublicSearchScreen search = searchState == null ? null : new PublicSearchScreen(searchState);
        if (address == null) {
            if (search != null) search.show();
            else if (state.getBoolean("linkInput")) input();
            return;
        }
        if (search == null) openAddress(address);
        else search.openResult(address);
        applySavedPosition(state);
    }

    private void applySavedPosition(Bundle state) {
        if (contentScroll == null) return;
        pendingScroll = state.getInt("scroll", -1);
        pendingPost = state.getString("post");
        pendingPostOffset = state.getInt("postOffset");
        ArrayList<String> translated = state.getStringArrayList("translated");
        ArrayList<String> expanded = state.getStringArrayList("expanded");
        if (translated != null) translatedPosts.addAll(translated);
        if (expanded != null) expandedPosts.addAll(expanded);
        speechPost = state.getString("speechPost");
        speechKey = state.getString("speechKey", "");
        savedSentence = state.getInt("speechSentence");
    }

    private static Rect postBounds(ScrollView scroll, View card) {
        Rect bounds = new Rect(0, 0, card.getWidth(), card.getHeight());
        scroll.offsetDescendantRectToMyCoords(card, bounds);
        return bounds;
    }

    private static final java.util.regex.Pattern LINK_INPUT = java.util.regex.Pattern.compile(
            "(?i)(?:[a-z][a-z0-9+.-]*://|\\btg:|\\b(?:t\\.me|telegram\\.me)(?:[/?#]|\\b))");

    void input() {
        dismiss();
        OpenSourceSheet input = new OpenSourceSheet(activity, settings, activity.ui("telegram.open_app"),
                activity.ui("common.close"));
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setTextSize(settings.textSize(16));
        field.setHint(activity.ui("telegram.link_hint"));
        field.setContentDescription(activity.ui("telegram.link_hint"));
        field.setText(draft);
        row.addView(field, new LinearLayout.LayoutParams(0, -2, 1));

        Button paste = input.button(activity.ui("common.paste"), false);
        LinearLayout.LayoutParams pasteParams = new LinearLayout.LayoutParams(-2, -2);
        pasteParams.setMarginStart(dp(PlayerAppearance.CONTROL_GAP_DP));
        row.addView(paste, pasteParams);
        paste.setOnClickListener(view -> {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            android.content.ClipData data = clipboard == null ? null : clipboard.getPrimaryClip();
            if (data == null || data.getItemCount() == 0) return;
            CharSequence text = data.getItemAt(0).coerceToText(activity);
            if (text == null) return;
            field.setText(text);
            field.setSelection(field.length());
        });
        input.content().addView(row, new LinearLayout.LayoutParams(-1, -2));
        Button open = input.addAction(activity.ui("telegram.account_open_link"), R.drawable.ic_control_telegram,
                true, () -> openInput(draft.trim(), field));
        open.setEnabled(!draft.trim().isEmpty());
        input.addAction(activity.ui("telegram.search_public"), R.drawable.ic_telegram_search, false, () -> {
            String value = draft.trim();
            new PublicSearchScreen(isSearchQuery(value) ? value : "").show();
        });
        input.addAction(activity.ui("telegram.link_history"), R.drawable.ic_control_library, false,
                () -> showHistory(this::input, 0));
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                draft = text.toString();
                open.setEnabled(!draft.trim().isEmpty());
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
        dialog = input;
        input.show();
    }

    private static boolean isSearchQuery(String value) {
        return !value.isEmpty() && !value.startsWith("@") && !LINK_INPUT.matcher(value).find();
    }

    private final class PublicSearchScreen {
        private String query;
        private String inputText;
        private int filter;
        private int position;
        private List<TdJsonTelegramSessionClient.PublicChat> matches;
        private boolean incomplete;
        private boolean awaitingPosition;
        private EditText field;
        private LinearLayout body;
        private TextView status;
        private ScrollView scroll;

        PublicSearchScreen(String query) {
            this.query = query;
            inputText = query;
        }

        PublicSearchScreen(Bundle state) {
            query = state.getString("query", "");
            inputText = state.getString("input", query);
            filter = state.getInt("filter");
            position = state.getInt("position");
        }

        Bundle save(boolean visible) {
            Bundle state = new Bundle();
            state.putString("query", query);
            state.putString("input", visible ? field.getText().toString() : inputText);
            state.putInt("filter", filter);
            state.putInt("position", visible && !awaitingPosition ? scroll.getScrollY() : position);
            return state;
        }

        void openResult(String address) {
            open(address, this::show);
            returnSearch = this;
        }

        void show() {
            dismiss();
            activeSearch = this;
            awaitingPosition = position > 0;
            LinearLayout page = column();
            page.setFocusableInTouchMode(true);
            PlayerAppearance.addPageHeader(page, settings, activity.ui("telegram.search_public"), this::back);
            LinearLayout bar = new LinearLayout(activity);
            bar.setGravity(android.view.Gravity.CENTER_VERTICAL);
            field = new EditText(activity);
            field.setSingleLine(true);
            field.setInputType(InputType.TYPE_CLASS_TEXT);
            field.setTextSize(settings.textSize(16));
            field.setHint(activity.ui("telegram.search_hint"));
            field.setText(inputText);
            field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
            field.setOnEditorActionListener((view, id, event) -> {
                if (id != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
                submit();
                return true;
            });
            bar.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
            int target = dp(PlayerAppearance.MIN_TOUCH_DP);
            android.widget.ImageButton clear = new android.widget.ImageButton(activity);
            clear.setImageResource(R.drawable.ic_file_info_close);
            clear.setImageTintList(PlayerAppearance.IconRole.NEUTRAL.tint(activity));
            clear.setContentDescription(activity.ui("telegram.search_clear"));
            setSearchRipple(clear);
            clear.setOnClickListener(view -> {
                field.setText("");
                query = "";
                position = 0;
                awaitingPosition = false;
                matches = null;
                pendingPublicSearch = null;
                generation++;
                body.removeAllViews();
                status.setText(activity.ui("telegram.search_hint"));
                field.requestFocus();
                android.view.inputmethod.InputMethodManager keyboard =
                        activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
                if (keyboard != null) keyboard.showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            });
            bar.addView(clear, new LinearLayout.LayoutParams(target, target));
            android.widget.ImageButton search = new android.widget.ImageButton(activity);
            search.setImageResource(R.drawable.ic_telegram_search);
            search.setImageTintList(PlayerAppearance.IconRole.NEUTRAL.tint(activity));
            search.setContentDescription(activity.ui("telegram.search_public"));
            setSearchRipple(search);
            search.setOnClickListener(view -> submit());
            bar.addView(search, new LinearLayout.LayoutParams(target, target));
            page.addView(bar, new LinearLayout.LayoutParams(-1, -2));

            android.widget.RadioGroup filters = new android.widget.RadioGroup(activity);
            filters.setOrientation(LinearLayout.HORIZONTAL);
            String[] choices = {"telegram.search_all", "telegram.search_channel", "telegram.search_group"};
            for (int index = 0; index < choices.length; index++) {
                int choice = index;
                android.widget.RadioButton button = new android.widget.RadioButton(activity);
                button.setId(View.generateViewId());
                button.setText(activity.ui(choices[index]));
                button.setTextSize(settings.textSize(14));
                button.setMinimumHeight(target);
                filters.addView(button, new android.widget.RadioGroup.LayoutParams(0, -2, 1));
                if (choice == filter) filters.check(button.getId());
                button.setOnClickListener(view -> {
                    if (filter == choice) return;
                    filter = choice;
                    position = 0;
                    awaitingPosition = false;
                    if (matches != null) render();
                });
            }
            page.addView(filters, new LinearLayout.LayoutParams(-1, -2));
            status = new TextView(activity);
            status.setTextSize(settings.textSize(15));
            status.setPadding(0, dp(6), 0, dp(6));
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            page.addView(status, new LinearLayout.LayoutParams(-1, -2));
            body = column(0);
            scroll = new ScrollView(activity);
            scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
            page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            AlertDialog screen = new PlayerAppearance.DialogBuilder(activity, settings).setView(page).create();
            screen.setOnCancelListener(ignored -> back());
            dialog = screen;
            page.requestFocus();
            screen.show();
            Window window = screen.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                        PlayerAppearance.color(activity, android.R.attr.colorBackground)));
                window.setLayout(-1, -1);
                configureSearchKeyboard(window, page);
            }
            if (matches != null) render();
            else if (query.isEmpty()) status.setText(activity.ui("telegram.search_hint"));
            else load(generation);
        }

        private void back() {
            input();
        }

        private void submit() {
            String value = field.getText().toString().trim();
            if (value.isEmpty()) {
                field.setError(activity.ui("telegram.search_hint"));
                return;
            }
            query = value;
            matches = null;
            position = 0;
            awaitingPosition = false;
            pendingPublicSearch = null;
            android.view.inputmethod.InputMethodManager keyboard =
                    activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(field.getWindowToken(), 0);
            load(++generation);
        }

        private void load(int request) {
            if (!valid(request)) return;
            body.removeAllViews();
            if (!(session.get() instanceof TdJsonTelegramSessionClient) || !connected()) {
                status.setText(activity.ui("telegram.search_connect"));
                pendingPublicSearch = () -> load(request);
                action(body, activity.ui("telegram.connect_account"), true, login);
                return;
            }
            body.addView(new android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleSmall),
                    new LinearLayout.LayoutParams(dp(24), dp(24)));
            status.setText(activity.ui("telegram.search_loading"));
            TdJsonTelegramSessionClient client = (TdJsonTelegramSessionClient) session.get();
            client.searchPublicGroups(query, (results, failed) -> {
                if (!valid(request)) return;
                if (session.get() != client || !connected()) {
                    load(request);
                    return;
                }
                matches = results;
                incomplete = failed;
                render();
            });
        }

        private void render() {
            body.removeAllViews();
            if (!awaitingPosition) scroll.scrollTo(0, 0);
            int visibleCount = 0;
            for (TdJsonTelegramSessionClient.PublicChat chat : matches) {
                if ((filter == 1 && !chat.channel) || (filter == 2 && chat.channel)) continue;
                if (visibleCount++ > 0) {
                    View divider = new View(activity);
                    divider.setBackgroundColor(PlayerAppearance.color(activity, android.R.attr.textColorSecondary));
                    divider.setAlpha(0.24f);
                    body.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
                }
                String handle = "@" + chat.username;
                String type = activity.ui(chat.channel ? "telegram.search_channel" : "telegram.search_group");
                Button row = actionButton(chat.title.isEmpty() ? handle : chat.title + "\n" + handle, false, () -> {
                    position = scroll.getScrollY();
                    inputText = field.getText().toString();
                    openResult(handle);
                });
                setSearchRipple(row);
                row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
                row.setPaddingRelative(dp(12), dp(10), dp(12), dp(10));
                int icon = chat.channel ? R.drawable.ic_telegram_history_channel : R.drawable.ic_telegram_search_group;
                android.graphics.drawable.Drawable leading = AppCompatResources.getDrawable(activity, icon).mutate();
                leading.setTintList(PlayerAppearance.IconRole.NEUTRAL.tint(activity));
                leading.setBounds(0, 0, dp(20), dp(20));
                row.setCompoundDrawablesRelative(leading, null, null, null);
                row.setCompoundDrawablePadding(dp(12));
                row.setContentDescription(type + " · " + row.getText());
                body.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            if (incomplete) {
                status.setText(activity.ui(matches.isEmpty() ? "telegram.search_failed" : "telegram.search_partial"));
                action(body, activity.ui("common.retry"), () -> {
                    if (!awaitingPosition) position = scroll.getScrollY();
                    awaitingPosition = position > 0;
                    matches = null;
                    load(++generation);
                });
            } else {
                status.setText(visibleCount == 0 ? activity.ui("telegram.search_empty")
                        : activity.ui("telegram.search_results", "count", Integer.toString(visibleCount)));
            }
            if (awaitingPosition && (!matches.isEmpty() || !incomplete)) {
                int request = generation;
                ScrollView results = scroll;
                results.post(() -> {
                    if (!valid(request) || !awaitingPosition) return;
                    results.scrollTo(0, position);
                    awaitingPosition = false;
                });
            }
        }

        private void setSearchRipple(View view) {
            android.util.TypedValue ripple = new android.util.TypedValue();
            if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
                view.setBackgroundResource(ripple.resourceId);
            }
        }
    }

    private static void configureSearchKeyboard(Window window, View page) {
        if (android.os.Build.VERSION.SDK_INT < 30) {
            configureLegacySearchKeyboard(window);
            return;
        }
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        WindowCompat.setDecorFitsSystemWindows(window, false);
        int left = page.getPaddingLeft();
        int top = page.getPaddingTop();
        int right = page.getPaddingRight();
        int bottom = page.getPaddingBottom();
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(page, (view, insets) -> {
            androidx.core.graphics.Insets visible = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            view.setPadding(left + visible.left, top + visible.top,
                    right + visible.right, bottom + visible.bottom);
            return insets;
        });
        androidx.core.view.ViewCompat.requestApplyInsets(page);
    }

    @SuppressWarnings("deprecation") // Android 8–10 resize the dialog through its window.
    private static void configureLegacySearchKeyboard(Window window) {
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }

    private void openInput(String value, EditText field) {
        try {
            open(TelegramLink.parse(value), this::input);
        } catch (Exception invalid) {
            List<String> links = TelegramLink.extract(value);
            if (links.isEmpty()) field.setError(activity.ui("telegram.link_required"));
            else share(value);
        }
    }

    private void open(String address, Runnable back) {
        try {
            open(TelegramLink.parse(address), back);
        } catch (Exception invalid) {
            Toast.makeText(activity, activity.ui("telegram.invalid_link"), Toast.LENGTH_SHORT).show();
        }
    }

    private void open(TelegramLink link, Runnable back) {
        dismiss(true);
        draft = link.url.toString();
        currentAddress = draft;
        remember(draft);
        int request = generation;
        resolveReadingAccount(account -> {
            if (generation == request) readingAccount = account;
        });
        openPostLink = target -> {
            if (valid(request) && !link.url.equals(target.url)) {
                Bundle state = saveState();
                PublicSearchScreen search = returnSearch;
                open(target, () -> {
                    open(link, back);
                    returnSearch = search;
                    if (state != null) applySavedPosition(state);
                });
                returnSearch = search;
            }
        };
        LinearLayout layout = column(0);
        PlayerAppearance.addPageHeader(layout, settings, activity.ui("telegram.content"), back,
                heading -> {
                    contentHeading = heading;
                    heading.setMaxLines(1);
                    heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
                }, contentOptions(link));
        addModelStatus(layout);
        ScrollView scroll = new ScrollView(activity) {
            private float touchStart;

            @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
                super.onWindowFocusChanged(hasWindowFocus);
                if (contentScroll == this) scheduleNearbyTranslations();
            }

            @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                    touchStart = event.getY();
                } else if (event.getActionMasked() == android.view.MotionEvent.ACTION_MOVE
                        && Math.abs(touchStart - event.getY()) > dp(8)) {
                    pendingScroll = -1;
                    pendingPost = null;
                }
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP
                        && touchStart - event.getY() >= dp(24) && loadNearEnd != null) loadNearEnd.run();
                return super.dispatchTouchEvent(event);
            }
        };
        contentScroll = scroll;
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (y != oldY) {
                loadNearbyPreviews(scroll, false);
                scrollDirection = y > oldY ? 1 : -1;
                scheduleNearbyTranslations();
            }
            if (y > oldY && pendingPost == null && pendingScroll < 0 && loadNearEnd != null) {
                loadNearEnd.run();
            }
            if (playback != null) playback.checkVisibility();
            if (readingPost != null) {
                Rect bounds = postBounds(scroll, readingPost.card);
                int midpoint = y + scroll.getHeight() / 2;
                if ((y > oldY && bounds.bottom <= midpoint) || (y < oldY && bounds.top >= midpoint)) {
                    stopPostSpeech();
                }
            }
        });
        LinearLayout body = link.isPublicPost() ? column(16) : column();
        scroll.addView(body);
        scroll.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (contentScroll != scroll || scroll.getHeight() == 0) return;
            if (pendingPost != null) {
                if (translatedPosts.contains(pendingPost) && detectingPostLanguages.contains(pendingPost)) return;
                View card = postCards.get(pendingPost);
                if (card != null && card.isAttachedToWindow() && card.getHeight() > 0) {
                    int offset = Math.min(pendingPostOffset, card.getHeight() - 1);
                    int target = postBounds(scroll, card).top + offset;
                    if (resumedPosition != null && target + scroll.getHeight() > body.getHeight()) {
                        // A standalone post can end before the original channel viewport did.
                        int minimumHeight = target + scroll.getHeight();
                        if (body.getMinimumHeight() < minimumHeight) {
                            body.setMinimumHeight(minimumHeight);
                            return;
                        }
                    }
                    scroll.scrollTo(0, target);
                    pendingPost = null;
                    pendingScroll = -1;
                    scheduleNearbyTranslations();
                    loadNearbyPreviews(scroll, true);
                    if (loadNearEnd != null) loadNearEnd.run();
                }
                return;
            }
            loadNearbyPreviews(scroll, true);
            if (loadNearEnd != null) loadNearEnd.run();
            if (pendingScroll < 0) return;
            int target = pendingScroll;
            scroll.scrollTo(0, target);
            if (scroll.getScrollY() == target) {
                pendingScroll = -1;
                scheduleNearbyTranslations();
            }
        });
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        AlertDialog screen = new PlayerAppearance.DialogBuilder(activity, settings).setView(layout).create();
        dialog = screen;
        screen.setOnCancelListener(d -> back.run());
        screen.setOnDismissListener(d -> {
            if (dialog == screen) dismiss();
        });
        screen.show();
        Window window = screen.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    PlayerAppearance.color(activity, android.R.attr.colorBackground)));
            window.setLayout(-1, -1);
        }
        label(body, link.isPrivatePost() ? activity.ui("telegram.private_post") : link.url.toString());
        if (!link.isComment()) showSaved(body, link);
        LinearLayout content = column(0);
        body.addView(content);

        if (link.isComment()) {
            label(content, activity.ui("telegram.no_comment_preview"));
            addTelegramFallback(content, link);
        } else if (link.isPrivatePost()) {
            loadAccount(link, content, request);
        } else if (link.url.getPath().matches("/c/[1-9][0-9]{0,12}")) {
            loadPrivateChannel(link, content, request);
        } else if (link.isInvite()) {
            showInvite(link, content, request);
        } else if (link.isPublicPost()) {
            label(content, activity.ui("telegram.loading"));
            loadPublicPostPreview(link, content, request, back);
        } else if (link.channel != null || link.isBotProfile()) {
            label(content, activity.ui("telegram.loading"));
            jobs.add(network.submit(() -> {
                try {
                    TelegramPublicContent result = TelegramPublicContent.load(link);
                    activity.runOnUiThread(() -> {
                        if (!valid(request)) return;
                        render(link, content, result, request);
                    });
                } catch (Exception failure) {
                    activity.runOnUiThread(() -> {
                        if (!valid(request)) return;
                        if (link.isBotProfile()) {
                            render(link, content, new TelegramPublicContent(), request);
                            return;
                        }

                        content.removeAllViews();
                        label(content, activity.ui("telegram.preview_failed"));
                        addTelegramOpenActions(content, activity.ui("common.retry"), link, () -> {
                            Bundle state = saveState();
                            PublicSearchScreen search = returnSearch;
                            open(link, back);
                            returnSearch = search;
                            if (state != null) applySavedPosition(state);
                        });
                        if (link.channel != null) {
                            LinearLayout recent = column(0);
                            content.addView(recent);
                            if (connected()) {
                                action(recent, activity.ui("telegram.load_with_account"),
                                        () -> loadRecentPosts(link, recent, request));
                            } else {
                                loadRecentPosts(link, recent, request);
                            }
                        }
                    });
                }
            }));
        } else {
            label(content, activity.ui("telegram.no_preview"));
            addTelegramFallback(content, link);
        }
    }

    private void loadPublicPostPreview(TelegramLink link, LinearLayout body, int request, Runnable back) {
        jobs.add(network.submit(() -> {
            TelegramPublicContent preview;
            try {
                preview = TelegramPublicContent.load(link);
            } catch (Exception failure) {
                preview = null;
            }
            TelegramPublicContent result = preview;
            activity.runOnUiThread(() -> {
                if (!valid(request)) return;
                if (result == null || result.posts.isEmpty()) showPublicPostUnavailable(link, body, request, back);
                else render(link, body, result, request);
            });
        }));
    }

    private void showPublicPostUnavailable(TelegramLink link, LinearLayout body, int request, Runnable back) {
        body.removeAllViews();
        label(body, activity.ui("telegram.preview_failed"));

        FrameLayout retryRow = new FrameLayout(activity);
        Button retry = previewAction("common.retry", R.drawable.ic_control_refresh, PlayerAppearance.ButtonRole.PRIMARY);
        retryRow.addView(retry, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(-1, -2);
        retryParams.topMargin = dp(16);
        body.addView(retryRow, retryParams);

        Button account = previewAction(connected() ? "telegram.load_with_account" : "telegram.connect_account",
                R.drawable.ic_control_account, PlayerAppearance.ButtonRole.SECONDARY);
        addPreviewAction(body, account, 8, () -> {
            if (!valid(request)) return;
            if (connected()) {
                loadAccount(link, body, request);
            } else {
                pendingPostLoad = () -> loadAccount(link, body, request);
                login.run();
            }
        });
        Button latest = previewAction("telegram.reading_latest", R.drawable.ic_telegram_history_post,
                PlayerAppearance.ButtonRole.UTILITY);
        addPreviewAction(body, latest, 16, () -> {
            String channel = resumedPosition == null ? "https://t.me/" + link.channel : resumedPosition.channel;
            open(channel, back != null ? back : readingBack != null ? readingBack : this::input);
        });
        Button external = previewAction("telegram.open_external", R.drawable.ic_control_open,
                PlayerAppearance.ButtonRole.UTILITY);
        addPreviewAction(body, external, 8, () -> activity.openTelegramPost(link.source.url));

        retry.setOnClickListener(view -> {
            if (!valid(request) || !retry.isEnabled()) return;
            retry.setEnabled(false);
            account.setEnabled(false);
            latest.setEnabled(false);
            external.setEnabled(false);
            retry.setPadding(dp(36), dp(8), dp(36), dp(8));
            retry.setText(activity.ui("telegram.loading"));
            android.widget.ProgressBar progress = new android.widget.ProgressBar(activity, null,
                    android.R.attr.progressBarStyleSmall);
            progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(dp(18), dp(18),
                    Gravity.START | Gravity.CENTER_VERTICAL);
            progressParams.setMarginStart(dp(12));
            retryRow.addView(progress, progressParams);
            loadPublicPostPreview(link, body, request, back);
        });
    }

    private Button previewAction(String key, int icon, PlayerAppearance.ButtonRole role) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setTextSize(settings.textSize(15));
        button.setPadding(dp(16), dp(8), dp(16), dp(8));
        if (role == PlayerAppearance.ButtonRole.UTILITY) {
            PlayerAppearance.styleButton(button, role, settings, AppSettings.BUTTON_OUTLINED);
        } else {
            PlayerAppearance.styleFilledButton(button, role, settings);
        }
        String title = activity.ui(key);
        android.graphics.drawable.Drawable image = AppCompatResources.getDrawable(activity, icon).mutate();
        image.setTint(button.getCurrentTextColor());
        android.graphics.drawable.Drawable spacedIcon = new android.graphics.drawable.InsetDrawable(image, 0, 0, dp(8), 0);
        spacedIcon.setBounds(0, 0, dp(18) + dp(8), dp(18));
        SpannableString titleWithIcon = new SpannableString("\uFFFC\u2060" + title);
        titleWithIcon.setSpan(new android.text.style.ImageSpan(spacedIcon, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE),
                0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(titleWithIcon);
        return button;
    }

    private void addPreviewAction(LinearLayout body, Button button, int spacing, Runnable action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(spacing);
        body.addView(button, params);
        button.setOnClickListener(view -> action.run());
    }

    private void loadAccount(TelegramLink link, LinearLayout body, int request) {
        if (!valid(request)) return;
        body.removeAllViews();
        Runnable retry = () -> loadAccount(link, body, request);
        if (!(session.get() instanceof TdJsonTelegramSessionClient) || !connected()) {
            pendingPostLoad = retry;
            label(body, activity.ui("telegram.connect_for_post"));
            addTelegramOpenActions(body, activity.ui("telegram.connect_account"), link, login);
            return;
        }
        label(body, activity.ui("telegram.loading_with_account"));
        TdJsonTelegramSessionClient client = (TdJsonTelegramSessionClient) session.get();
        client.previewMessage(link, (result, denied) -> {
            if (!valid(request)) return;
            body.removeAllViews();
            if (session.get() != client || !connected()) {
                loadAccount(link, body, request);
            } else if (result != null) {
                updateContentHeading(result.title);
                renderPosts(body, result.posts, request, true);
            } else if (denied) {
                label(body, activity.ui("telegram.no_permission"));
                addResumeFallback(body, null);
                action(body, activity.ui("telegram.open_external"), true, () -> activity.openTelegramPost(link.source.url));
            } else {
                label(body, activity.ui("telegram.account_load_failed"));
                addResumeFallback(body, null);
                addTelegramOpenActions(body, activity.ui("common.retry"), link, retry);
            }
        });
    }

    private boolean connected() {
        TelegramSessionClient client = session.get();
        return client != null && client.authorizationState() == TelegramAuthorizationFlow.State.READY;
    }

    private void resolveReadingAccount(Consumer<String> callback) {
        TelegramSessionClient client = session.get();
        if (client == null) {
            callback.accept("guest");
        } else if (client instanceof TdJsonTelegramSessionClient && connected()) {
            ((TdJsonTelegramSessionClient) client).readingAccount(id -> {
                if (session.get() == client && connected() && id > 0) callback.accept(Long.toString(id));
            });
        }
    }

    private View contentOptions(TelegramLink link) {
        android.widget.ImageButton options = new android.widget.ImageButton(activity);
        options.setImageResource(R.drawable.ic_control_more);
        options.setImageTintList(PlayerAppearance.IconRole.NEUTRAL.tint(activity));
        options.setScaleType(ImageView.ScaleType.CENTER);
        options.setContentDescription(activity.ui("common.options"));
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            options.setBackgroundResource(ripple.resourceId);
        }
        options.setOnClickListener(anchor -> {
            PlayerPopupMenu menu = new PlayerPopupMenu(anchor, settings);
            String share = activity.ui("telegram.share_link");
            menu.add(share).setOnMenuItemClickListener(item -> {
                android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, link.url.toString());
                launchShareSheet(send, share);
                return true;
            });
            menu.show();
        });
        return options;
    }

    private void updateContentHeading(String title) {
        if (contentHeading != null && !title.isEmpty()) contentHeading.setText(title);
    }

    private void loadPrivateChannel(TelegramLink link, LinearLayout body, int request) {
        if (!valid(request)) return;
        body.removeAllViews();
        if (!(session.get() instanceof TdJsonTelegramSessionClient) || !connected()) {
            label(body, activity.ui("telegram.connect_for_post"));
            pendingChannelLoad = () -> loadPrivateChannel(link, body, request);
            action(body, activity.ui("telegram.connect_account"), login);
            return;
        }
        long channelId = Long.parseLong(link.url.getPath().substring(3));
        openInvitedChat((TdJsonTelegramSessionClient) session.get(), -1_000_000_000_000L - channelId,
                link, body, request);
    }

    private void showInvite(TelegramLink link, LinearLayout body, int request) {
        LinearLayout preview = column(0);
        LinearLayout controls = column(0);
        body.addView(preview);
        body.addView(controls);
        ((LinearLayout.LayoutParams) controls.getLayoutParams()).topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        jobs.add(network.submit(() -> {
            try {
                TelegramPublicContent data = TelegramPublicContent.load(link);
                activity.runOnUiThread(() -> {
                    if (!valid(request) || preview.getParent() != body) return;
                    preview.removeAllViews();
                    updateContentHeading(data.title);
                    image(preview, data.image, request);
                    if (!data.description.isEmpty()) label(preview, data.description);
                });
            } catch (Exception ignored) {
                // TDLib can still check an invite without a web preview.
            }
        }));
        checkInvite(link, body, preview, controls, request, false);
    }

    private void checkInvite(TelegramLink link, LinearLayout body, LinearLayout preview,
                             LinearLayout controls, int request, boolean retrying) {
        if (!valid(request)) return;
        controls.removeAllViews();
        Runnable retry = () -> checkInvite(link, body, preview, controls, request, true);
        TelegramSessionClient active = session.get();
        if (!(active instanceof TdJsonTelegramSessionClient) || !connected()) {
            pendingChannelLoad = retry;
            label(controls, activity.ui("telegram.invite"));
            action(controls, activity.ui("telegram.sign_in_action"), true, login);
            addTelegramFallback(controls, link);
            return;
        }
        TdJsonTelegramSessionClient client = (TdJsonTelegramSessionClient) active;
        String address = "https://t.me" + link.url.getRawPath().replaceFirst("/$", "")
                .replaceFirst("^/joinchat/", "/+");
        if (retrying) {
            addTelegramOpenActions(controls, activity.ui("models.checking"), link, retry).setEnabled(false);
        } else {
            label(controls, activity.ui("telegram.checking_invite"));
        }
        client.checkInvite(address, info -> {
            if (!valid(request)) return;
            if (session.get() != client || !connected()) {
                retry.run();
                return;
            }
            if (!"chatInviteLinkInfo".equals(info.optString("@type"))) {
                showInviteError(controls, link, info, retry);
                return;
            }
            if (preview.getChildCount() == 0 && !info.optString("title").isEmpty()) {
                label(preview, info.optString("title"));
            }
            long chatId = info.optLong("chat_id");
            Runnable showJoin = () -> {
                if (client.isInvitePending(address)) {
                    showJoinPending(controls, link, retry);
                    return;
                }
                controls.removeAllViews();
                if (info.optJSONObject("subscription_info") != null) {
                    label(controls, activity.ui("telegram.paid_invite"));
                    addTelegramFallback(controls, link);
                } else {
                    boolean approval = info.optBoolean("creates_join_request");
                    label(controls, activity.ui("telegram.invite"));
                    addTelegramOpenActions(controls, approval ? activity.ui("telegram.join_request") : "Tham gia", link, () -> {
                        if (session.get() != client || !connected()) {
                            retry.run();
                            return;
                        }
                        controls.removeAllViews();
                        label(controls, approval ? activity.ui("telegram.join_request_pending") : activity.ui("telegram.joining"));
                        client.joinInvite(address, result -> {
                            if (!valid(request)) return;
                            if (session.get() != client || !connected()) {
                                retry.run();
                            } else if ("chat".equals(result.optString("@type")) && result.optLong("id") != 0) {
                                openInvitedChat(client, result.optLong("id"), link, body, request);
                            } else if (client.isInvitePending(address)) {
                                showJoinPending(controls, link, retry);
                            } else {
                                showInviteError(controls, link, result, retry);
                            }
                        });
                    });
                }
            };
            if (chatId == 0) {
                showJoin.run();
                return;
            }
            client.checkInviteMembership(chatId, member -> {
                if (!valid(request)) return;
                if (session.get() != client || !connected()) {
                    retry.run();
                } else if (member == null) {
                    showInviteError(controls, link, new JSONObject(), retry);
                } else if (member) {
                    if (pendingPost != null) {
                        openInvitedChat(client, chatId, link, body, request);
                        return;
                    }
                    controls.removeAllViews();
                    JSONObject type = info.optJSONObject("type");
                    boolean channel = type == null ? info.optBoolean("is_channel")
                            : "inviteLinkChatTypeChannel".equals(type.optString("@type"));
                    addTelegramOpenActions(controls, channel ? activity.ui("telegram.open_channel") : activity.ui("telegram.open_group"), link,
                            () -> openInvitedChat(client, chatId, link, body, request));
                } else {
                    showJoin.run();
                }
            });
        });
    }

    private void showJoinPending(LinearLayout controls, TelegramLink link, Runnable retry) {
        controls.removeAllViews();
        label(controls, activity.ui("telegram.waiting_approval"));
        action(controls, activity.ui("common.check_again"), retry);
        addTelegramFallback(controls, link);
    }

    private void showInviteError(LinearLayout controls, TelegramLink link, JSONObject response, Runnable retry) {
        controls.removeAllViews();
        String error = response.optString("message");
        if ("INVITE_HASH_EXPIRED".equals(error) || "INVITE_HASH_INVALID".equals(error)
                || "INVITE_HASH_EMPTY".equals(error)) {
            label(controls, activity.ui("telegram.invite_expired"));
            addTelegramFallback(controls, link);
        } else {
            label(controls, activity.ui("telegram.invite_unknown"));
            addTelegramOpenActions(controls, activity.ui("common.retry"), link, retry);
        }
    }

    private void openInvitedChat(TdJsonTelegramSessionClient client, long chatId, TelegramLink link,
                                 LinearLayout body, int request) {
        body.removeAllViews();
        LinearLayout posts = column(0);
        LinearLayout footer = column(0);
        body.addView(posts);
        body.addView(footer);
        ((LinearLayout.LayoutParams) footer.getLayoutParams()).topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        addTelegramFallback(body, link);
        class InviteHistory {
            void load(long before) {
                if (!valid(request)) return;
                loadNearEnd = null;
                if (session.get() != client || !connected()) {
                    body.removeAllViews();
                    showInvite(link, body, request);
                    return;
                }
                footer.removeAllViews();
                label(footer, before == 0 ? activity.ui("telegram.loading") : activity.ui("telegram.loading_older"));
                client.previewInvitedChat(chatId, before, (result, oldest) -> {
                    if (!valid(request)) return;
                    if (session.get() != client || !connected()) {
                        body.removeAllViews();
                        showInvite(link, body, request);
                        return;
                    }
                    footer.removeAllViews();
                    if (result == null) {
                        label(footer, before == 0 ? activity.ui("telegram.load_failed")
                                : activity.ui("telegram.older_failed"));
                        action(footer, activity.ui("common.retry"), true, () -> load(before));
                        return;
                    }
                    if (before == 0) updateContentHeading(result.title);
                    renderPage(result);
                    if (before > 0 && oldest >= before) {
                        label(footer, activity.ui("telegram.no_more_posts"));
                        finishRestoreIfMissing();
                    } else if (oldest == 0) {
                        label(footer, before == 0 ? activity.ui("telegram.no_posts")
                                : activity.ui("telegram.no_older_access"));
                        finishRestoreIfMissing();
                    } else if (before == 0 && result.posts.size() == 1) {
                        load(oldest);
                    } else {
                        if (pendingPost != null && !postCards.containsKey(pendingPost)) {
                            long anchor = TelegramPostPagination.inviteMessageId(pendingPost);
                            if (anchor > 0 && anchor < oldest) {
                                load(oldest);
                                return;
                            }
                            finishRestoreIfMissing();
                        }
                        autoPage(posts, request, () -> load(oldest));
                    }
                });
            }

            void renderPage(TelegramPublicContent result) {
                for (TelegramPublicContent.Post post : result.posts) {
                    if (postCards.containsKey(post.url)) continue;
                    if (post.url.startsWith("tdlib:")) {
                        LinearLayout card = column(0);
                        posts.addView(card);
                        postCards.put(post.url, card);
                        label(card, formatDate(post.date));
                        image(card, post.image, post.previewFile, request, null);
                        if (!post.text.isEmpty()) postText(card, post, null);
                        if (!post.attachment.isEmpty()) label(card, post.attachment);
                        if (post.video) label(card, activity.ui("telegram.play_external"));
                    } else {
                        renderPosts(posts, java.util.Collections.singletonList(post), request);
                    }
                }
            }
        }
        new InviteHistory().load(0);
    }

    void onReady() {
        if (refreshReadingHistory != null) refreshReadingHistory.run();
        int request = generation;
        resolveReadingAccount(account -> {
            if (generation == request && currentAddress != null) readingAccount = account;
        });
        if (pendingPublicSearch != null) {
            Runnable search = pendingPublicSearch;
            pendingPublicSearch = null;
            search.run();
        } else if (pendingChannelLoad != null) {
            Runnable load = pendingChannelLoad;
            pendingChannelLoad = null;
            load.run();
        } else if (pendingPostLoad != null) {
            Runnable load = pendingPostLoad;
            pendingPostLoad = null;
            load.run();
        }
    }

    private void render(TelegramLink link, LinearLayout body, TelegramPublicContent data, int request) {
        body.removeAllViews();
        updateContentHeading(data.title);
        image(body, data.image, request);
        if (!data.description.isEmpty()) label(body, data.description);
        if (link.isBotProfile()) {
            label(body, activity.ui("telegram.bot_help"));
            action(body, activity.ui("telegram.open_bot"), () -> activity.openTelegramBot(link));
        } else if (link.channel != null && data.posts.isEmpty()) {
            LinearLayout recent = column(0);
            body.addView(recent);
            loadRecentPosts(link, recent, request);
            addTelegramFallback(body, link);
        } else if (link.channel != null) {
            showRecentPosts(link, body, data.posts, request, null);
            addTelegramFallback(body, link);
        } else {
            if (data.posts.size() > 1) label(body, activity.ui("telegram.album_items"));
            renderPosts(body, data.posts, request);
        }
    }

    private void loadRecentPosts(TelegramLink link, LinearLayout body, int request) {
        if (!valid(request)) return;
        body.removeAllViews();
        if (!(session.get() instanceof TdJsonTelegramSessionClient) || !connected()) {
            label(body, activity.ui("telegram.preview_no_posts"));
            action(body, activity.ui("telegram.connect_account"), () -> {
                pendingChannelLoad = () -> loadRecentPosts(link, body, request);
                login.run();
            });
            return;
        }
        label(body, activity.ui("telegram.loading_recent"));
        TdJsonTelegramSessionClient client = (TdJsonTelegramSessionClient) session.get();
        client.previewRecentPosts(link.channel, result -> {
            if (!valid(request) || session.get() != client || !connected()) return;
            body.removeAllViews();
            if (result == null) {
                label(body, activity.ui("telegram.recent_failed"));
                action(body, activity.ui("common.retry"), () -> loadRecentPosts(link, body, request));
            } else if (result.posts.isEmpty()) {
                label(body, activity.ui("telegram.no_displayable_posts"));
                action(body, activity.ui("common.reload"), () -> loadRecentPosts(link, body, request));
            } else {
                updateContentHeading(result.title);
                showRecentPosts(link, body, result.posts, request, client);
            }
        });
    }

    private void showRecentPosts(TelegramLink link, LinearLayout body,
                                 List<TelegramPublicContent.Post> items, int request,
                                 TdJsonTelegramSessionClient client) {
        LinearLayout posts = column(0);
        body.addView(posts);
        LinearLayout footer = column(0);
        body.addView(footer);
        ((LinearLayout.LayoutParams) footer.getLayoutParams()).topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        TelegramPostPagination pagination = new TelegramPostPagination(items);
        class Pages {
            boolean loading;
            boolean ended;
            boolean failed;
            boolean useAccount = client != null;

            void next() {
                if (!valid(request) || loading || ended) return;
                long before = pagination.before();
                if (before <= 1) {
                    ended = true;
                    footer.removeAllViews();
                    label(footer, activity.ui("telegram.no_more_posts"));
                    finishRestoreIfMissing();
                    return;
                }
                loading = true;
                failed = false;
                footer.removeAllViews();
                label(footer, activity.ui("telegram.loading_older"));
                TdJsonTelegramSessionClient pageClient = useAccount && connected()
                        && session.get() instanceof TdJsonTelegramSessionClient
                        ? (TdJsonTelegramSessionClient) session.get() : null;
                Consumer<TelegramPublicContent> complete = result -> {
                    if (!valid(request)) return;
                    loading = false;
                    footer.removeAllViews();
                    if (result == null || (useAccount && (session.get() != pageClient || !connected()))) {
                        failed = true;
                        label(footer, activity.ui("telegram.older_failed"));
                        action(footer, activity.ui("common.retry"), this::next);
                        return;
                    }
                    List<TelegramPublicContent.Post> older = pagination.acceptOlder(result.posts);
                    if (older.isEmpty()) {
                        if (!useAccount && connected() && session.get() instanceof TdJsonTelegramSessionClient) {
                            useAccount = true;
                            next();
                            return;
                        }
                        ended = true;
                        finishRestoreIfMissing();
                        label(footer, useAccount ? activity.ui("telegram.no_more_posts")
                                : activity.ui("telegram.web_no_more_posts"));
                        return;
                    }
                    renderPosts(posts, older, request);
                    continueRestore();
                };
                if (useAccount) {
                    if (pageClient == null) {
                        complete.accept(null);
                    } else {
                        pageClient.previewRecentPosts(link.channel, before, complete);
                    }
                } else {
                    jobs.add(network.submit(() -> {
                        TelegramPublicContent result;
                        try {
                            result = TelegramPublicContent.loadOlder(link, before);
                        } catch (Exception failure) {
                            result = null;
                        }
                        TelegramPublicContent page = result;
                        activity.runOnUiThread(() -> complete.accept(page));
                    }));
                }
            }

            void continueRestore() {
                if (pendingPost == null || postCards.containsKey(pendingPost)) return;
                if (pagination.mayContain(TelegramPostPagination.postId(pendingPost))) {
                    posts.post(() -> {
                        if (valid(request) && pendingPost != null && !postCards.containsKey(pendingPost)
                                && pagination.mayContain(TelegramPostPagination.postId(pendingPost))) next();
                    });
                } else {
                    finishRestoreIfMissing();
                }
            }

        }
        Pages pages = new Pages();
        renderPosts(posts, items, request);
        pages.continueRestore();
        autoPage(posts, request, () -> {
            if (!pages.failed) pages.next();
        });
    }

    private void finishRestoreIfMissing() {
        if (pendingPost != null && !postCards.containsKey(pendingPost)) {
            pendingPost = null;
            pendingScroll = -1;
        }
    }

    private void renderPosts(LinearLayout body, List<TelegramPublicContent.Post> posts,
                             int request) {
        renderPosts(body, posts, request, false);
    }

    private void renderPosts(LinearLayout body, List<TelegramPublicContent.Post> posts,
                             int request, boolean accountPost) {
        if (accountPost && posts.size() > 1) label(body, activity.ui("telegram.album_items"));
        int shown = 0;
        boolean hasVideo = false;
        for (TelegramPublicContent.Post post : posts) {
            try {
                TelegramLink item = TelegramLink.parse(post.url);
                File local = saved(item);
                hasVideo |= post.video || local != null;
                shown++;
                String meta = String.join(" · ", post.author, formatDate(post.date))
                        .replaceFirst("^( · )|( · )$", "").trim();
                LinearLayout card = column(4);
                PlayerAppearance.styleSurface(card, PlayerAppearance.color(activity,
                        android.R.attr.colorBackgroundFloating), false);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
                params.bottomMargin = dp(12);
                body.addView(card, params);
                postCards.put(post.url, card);
                PostTranslationControls translation = TelegramPostTranslation.hasText(post.text)
                        ? new PostTranslationControls(post, request, card) : null;
                if (post.video || local != null || translation != null) {
                    LinearLayout header = new LinearLayout(activity);
                    header.setOrientation(LinearLayout.HORIZONTAL);
                    header.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    TextView timestamp = new TextView(activity);
                    timestamp.setText(meta);
                    timestamp.setTextSize(15);
                    header.addView(timestamp, new LinearLayout.LayoutParams(0, -2, 1));
                    boolean video = post.video || local != null;
                    Button menu = addPostMenu(header, item, video && post.canSave,
                            video && local == null && post.saveVerified,
                            video && local == null && post.canSave && !post.saveVerified, translation);
                    if (!video) menu.setVisibility(View.GONE);
                    if (translation != null) translation.menu = menu;
                    card.addView(header, new LinearLayout.LayoutParams(-1, -2));
                } else if (!meta.isEmpty()) {
                    label(card, meta);
                }
                String page = TelegramPublicContent.playerPage(item);
                boolean nativeStream = connected() && !item.isComment()
                        && (item.isPublicPost() || item.isPrivatePost());
                String playbackRestriction = local == null && !nativeStream
                        ? unavailableEmbeds.get(item.url.toString()) : null;
                Consumer<android.widget.FrameLayout> mediaAction = local != null ? frame -> showNativePlayer(frame, local, item, null)
                        : !post.video ? null
                        : nativeStream ? frame -> showNativePlayer(frame, null, item, page)
                        : page == null || playbackRestriction != null ? null
                        : frame -> showEmbeddedPlayer(frame, item, page, false);
                image(card, post.image, post.previewFile, request, mediaAction);
                if (accountPost && (post.video || local != null) && (local != null || post.saveVerified)) {
                    action(card, activity.ui("player.play_video"), true, () -> openInMainPlayer(item, post.saveVerified));
                }
                if (post.video && mediaAction == null) {
                    label(card, playbackRestriction == null
                            ? activity.ui("telegram.no_playback_source") : playbackRestriction);
                    addTelegramFallback(card, item);
                }
                if (post.video && local == null && !post.canSave) {
                    label(card, activity.ui("telegram.save_restricted"));
                }
                if (!post.text.isEmpty()) postText(card, post, translation);
                if (translation != null) translationControls.put(card, translation);
                if (!post.attachment.isEmpty() && !activity.ui("telegram.photo").equals(post.attachment)) {
                    label(card, post.attachment);
                } else if (!post.video && post.text.isEmpty() && post.image.isEmpty()
                        && post.previewFile == 0 && post.attachment.isEmpty()) {
                    label(card, activity.ui("telegram.no_attachment_preview"));
                }
            } catch (Exception invalid) {
                // A malformed preview item does not prevent the rest of the page from loading.
            }
        }
        if (shown == 0) label(body, activity.ui("telegram.no_posts"));
        else if (accountPost && !hasVideo) label(body, activity.ui("telegram.no_video"));
        scheduleNearbyTranslations();
    }

    private void addStatusRow(LinearLayout layout, boolean recognition) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), 0, dp(16), 0);
        row.setMinimumHeight(dp(32));
        View dot = new View(activity);
        row.addView(dot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        android.widget.ProgressBar spinner = new android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleSmall);
        row.addView(spinner, new LinearLayout.LayoutParams(dp(14), dp(14)));
        TextView label = new TextView(activity);
        label.setTextSize(12);
        label.setPadding(dp(8), 0, dp(4), 0);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView more = new TextView(activity);
        more.setText("\u22ee");
        more.setTextSize(18);
        row.addView(more);
        if (recognition) {
            asrDot = dot;
            asrLabel = label;
            asrSpinner = spinner;
            row.setOnClickListener(this::asrMenu);
        } else {
            modelDot = dot;
            modelLabel = label;
            modelSpinner = spinner;
            row.setOnClickListener(this::modelMenu);
        }
        layout.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void asrChanged() {
        if (asrLabel == null || asr.key == null) return;
        renderAsr();
        preloadTranslationIfIdle();
    }

    private void preloadTranslationIfIdle() {
        if (!preloadPaused && !asr.lowMemory && asr.state != TelegramModelState.LOADING
                && postTranslation.current() == null && !activity.isSystemMemoryLow()) {
            postTranslation.preload(channelModel);
        }
    }

    private void renderAsr() {
        if (asrLabel == null || asr.key == null) return;
        asrLabel.removeCallbacks(checkAsrTransfer);
        OfflineModels models = activity.offlineModels();
        String transfer = asr.transferKey();
        boolean importing = asr.key.equals(models.voskImportLanguage)
                || (models.whisper.active() != null && asr.key.equals(models.whisper.active().id)
                && !transfer.equals(models.downloads.model()));
        boolean downloading = importing || (transfer.equals(models.downloads.model()) && models.downloads.active());
        TelegramModelState state = asr.state;
        String title = WhisperModel.from(asr.key) == null ? "Vosk " + activity.defaultLabel(asr.key)
                : activity.defaultLabel(asr.key);
        String status = activity.ui(state.label);
        if (downloading) {
            int percent = models.downloadPercent(transfer);
            status = percent < 0 ? activity.ui(importing ? "models.import" : "models.waiting_network")
                    : activity.ui(importing ? "models.import_progress" : "models.download_progress",
                            "progress", percent + "%");
            state = TelegramModelState.INSTALLING;
            asrLabel.postDelayed(checkAsrTransfer, 600);
        } else if (state == TelegramModelState.MISSING && asr.available() && !asrPaused) {
            asr.load(asr.key);
            return;
        } else if (state == TelegramModelState.READY && WhisperModel.from(asr.key) != null) {
            status = activity.ui("telegram.detector_ready");
        } else if (asr.busy()) {
            status = activity.ui("task.creating_transcript");
            state = TelegramModelState.TRANSLATING;
        } else if (asr.lowMemory) status = activity.ui("telegram.asr_memory");
        asrLabel.setText(activity.ui("telegram.model_status_line", "model", title, "status", status));
        showModelIndicator(asrDot, asrSpinner, state);
    }

    private void asrMenu(View anchor) {
        int request = generation;
        android.widget.PopupMenu popup = new android.widget.PopupMenu(activity, anchor);
        android.view.Menu options = popup.getMenu();
        boolean idle = playback == null;
        List<String> keys = asr.choices();
        options.add(activity.ui("telegram.asr_choose")).setEnabled(idle && !keys.isEmpty())
                .setOnMenuItemClickListener(item -> {
                    pickAsr("telegram.asr_choose", keys, asr.key, activity::defaultLabel, key -> {
                        asrPaused = false;
                        asr.load(key);
                    });
                    return true;
                });
        options.add(activity.ui("transcript.source_language")).setEnabled(idle).setOnMenuItemClickListener(item -> {
            List<String> languages = activity.recognitionLanguages();
            languages.add(0, "auto");
            pickAsr("transcript.source_language", languages, asr.configured, activity::languageName, language -> {
                asrPaused = false;
                asr.selectLanguage(language);
            });
            return true;
        });
        if (asr.state != TelegramModelState.LOADING && asr.available()) {
            options.add(activity.ui(asr.state == TelegramModelState.UNLOADED ? "telegram.model_load"
                    : "telegram.model_reload")).setEnabled(idle).setOnMenuItemClickListener(item -> {
                if (valid(request)) {
                    asrPaused = false;
                    asr.load(asr.key);
                }
                return true;
            });
        }
        if (asr.state == TelegramModelState.READY || asr.state == TelegramModelState.LOADING) {
            options.add(activity.ui("telegram.model_release")).setEnabled(idle).setOnMenuItemClickListener(item -> {
                if (valid(request)) {
                    asrPaused = true;
                    asr.release();
                    asrChanged();
                }
                return true;
            });
        }
        options.add(activity.ui("models.manage")).setOnMenuItemClickListener(item -> {
            Bundle saved = saveState();
            if (saved != null) {
                dismiss();
                activity.showTelegramModels(true, () -> restoreState(saved));
            }
            return true;
        });
        popup.show();
    }

    private void pickAsr(String title, List<String> keys, String current,
                         java.util.function.Function<String, String> label,
                         java.util.function.Consumer<String> selected) {
        int request = generation;
        postLanguageDialog = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(activity.ui(title))
                .setSingleChoiceItems(keys.stream().map(label).toArray(String[]::new), keys.indexOf(current),
                        (dialog, index) -> {
                            dialog.dismiss();
                            if (valid(request) && playback == null) selected.accept(keys.get(index));
                        }).setNegativeButton(activity.ui("common.cancel"), null).create();
        PlayerAppearance.showDialog(postLanguageDialog, settings);
    }

    void trimMemory() {
        if (asrLabel != null && playback == null && asr.state != TelegramModelState.MISSING) {
            asrPaused = true;
            asr.release();
            renderAsr();
        }
        if (requestedTranslations == 0) trimTranslationMemory();
    }

    private void addModelStatus(LinearLayout layout) {
        OfflineModels models = activity.offlineModels();
        if (channelModel == null) {
            String target = TelegramPostTranslation.supportedCode(settings.targetLanguage);
            channelModel = postTranslation.selected("auto", target == null ? AppSettings.DEFAULT_TARGET_LANGUAGE : target);
            if (!models.readyForTranslation(channelModel)
                    && models.m2mLarge.id.equals(models.defaults.get(ModelPreferences.Task.TELEGRAM))) {
                channelModel = models.m2mLarge;
            }
        }
        addStatusRow(layout, true);
        addStatusRow(layout, false);
        for (M2mModelStore model : models.translationModels()) models.m2mInstall(model).observers.add(installStatus);
        postTranslation.observe(() -> {
            renderModelStatus();
            if (postTranslation.ready() && !postTranslation.translating()
                    && requestedTranslations == 0 && prefetchingTranslation == null) scheduleNearbyTranslations();
        });
        if (asr.source == null) asr.selectLanguage(settings.sourceLanguage);
        asrChanged();
        renderModelStatus();
    }

    private M2mModelStore visibleModel() {
        return postTranslation.current() == null ? channelModel : postTranslation.current();
    }

    private void refreshInstallStatus() {
        if (modelLabel == null) return;
        preloadTranslationIfIdle();
        renderModelStatus();
    }

    private TelegramModelState modelState(M2mModelStore model) {
        OfflineModels models = activity.offlineModels();
        boolean transferring = models.m2mInstall(model).active
                || (model.id.equals(models.downloads.model()) && models.downloads.active() && !model.installed());
        return TelegramModelState.resolve(ContextModelStore.supported(), transferring, model.installed(),
                postTranslation.failed(), postTranslation.loading() || postTranslation.ready(),
                postTranslation.ready(), postTranslation.translating());
    }

    private void renderModelStatus() {
        if (modelLabel == null) return;
        M2mModelStore model = visibleModel();
        TelegramModelState state = modelState(model);
        String status = activity.ui(state.label);
        if (state == TelegramModelState.INSTALLING) {
            OfflineModels models = activity.offlineModels();
            OfflineModels.M2mInstall install = models.m2mInstall(model);
            if (!install.active) status = activity.ui("models.waiting_network");
            else if (install.total > 0 && !install.cancelled) {
                status = activity.ui(install.importing ? "models.import_progress" : "models.download_progress",
                        "progress", Math.min(100, install.bytes * 100 / install.total) + "%");
            } else status = activity.m2mStatus(models, model);
        }
        modelLabel.setText(activity.ui("telegram.model_status_line", "model", model.name, "status", status));
        showModelIndicator(modelDot, modelSpinner, state);
    }

    private static void showModelIndicator(View modelDot, android.widget.ProgressBar modelSpinner,
                                           TelegramModelState state) {
        boolean loading = state == TelegramModelState.LOADING;
        modelSpinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        modelDot.setVisibility(loading ? View.GONE : View.VISIBLE);
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(state.color);
        modelDot.setBackground(dot);
    }

    private void modelMenu(View anchor) {
        int request = generation;
        M2mModelStore model = visibleModel();
        TelegramModelState state = modelState(model);
        android.widget.PopupMenu popup = new android.widget.PopupMenu(activity, anchor);
        android.view.Menu options = popup.getMenu();
        boolean available = requestedTranslations == 0 && translationControls.values().stream()
                .noneMatch(controls -> controls.waiting != null);
        options.add(activity.ui("transcript.translation_model")).setEnabled(available)
                .setOnMenuItemClickListener(item -> {
                    OfflineModels models = activity.offlineModels();
                    M2mModelStore[] choices = models.translationModels().toArray(new M2mModelStore[0]);
                    postLanguageDialog = new PlayerAppearance.DialogBuilder(activity, settings)
                            .setTitle(activity.ui("transcript.translation_model"))
                            .setSingleChoiceItems(java.util.Arrays.stream(choices).map(choice -> choice.name).toArray(String[]::new),
                                    java.util.Arrays.asList(choices).indexOf(model), (picker, index) -> {
                                        picker.dismiss();
                                        if (valid(request)) loadModel(choices[index]);
                                    }).setNegativeButton(activity.ui("common.cancel"), null).create();
                    PlayerAppearance.showDialog(postLanguageDialog, settings);
                    return true;
                });
        if (state == TelegramModelState.MISSING) {
            options.add(activity.ui("models.fetch_missing")).setOnMenuItemClickListener(item -> {
                preloadPaused = false;
                activity.showTranslationModelSetup(model);
                return true;
            });
        } else if (state == TelegramModelState.UNLOADED || state == TelegramModelState.READY
                || state == TelegramModelState.FAILED) {
            options.add(activity.ui(state == TelegramModelState.UNLOADED
                    ? "telegram.model_load" : "telegram.model_reload")).setEnabled(available)
                    .setOnMenuItemClickListener(item -> {
                        if (valid(request)) loadModel(model);
                        return true;
                    });
        }
        if (postTranslation.current() != null && !postTranslation.failed()) {
            options.add(activity.ui("telegram.model_release")).setEnabled(available)
                    .setOnMenuItemClickListener(item -> {
                        if (valid(request)) trimTranslationMemory();
                        return true;
                    });
        }
        options.add(activity.ui("models.manage")).setOnMenuItemClickListener(item -> {
            Bundle stateBeforeSettings = saveState();
            if (stateBeforeSettings != null) {
                dismiss();
                activity.showTelegramModels(false, () -> restoreState(stateBeforeSettings));
            }
            return true;
        });
        popup.show();
    }

    private void loadModel(M2mModelStore model) {
        trimTranslationMemory();
        channelModel = model;
        preloadPaused = false;
        for (PostTranslationControls controls : translationControls.values()) {
            if (controls.waiting == null) {
                controls.chosen = null;
                controls.suppressPrefetch = false;
            }
        }
        postTranslation.preload(model);
        renderModelStatus();
    }

    void trimTranslationMemory() {
        if (modelLabel == null) return;
        preloadPaused = true;
        nearbyTranslations.clear();
        stopPrefetch();
        for (PostTranslationControls controls : translationControls.values()) {
            if (controls.job != null) {
                controls.stop();
                controls.setSource(controls.source);
            }
        }
        postTranslation.reset(false);
    }

    private void scheduleNearbyTranslations() {
        nearbyTranslations.clear();
        if (contentScroll == null) return;
        contentScroll.removeCallbacks(selectNearbyTranslations);
        if (contentScroll.hasWindowFocus()) {
            contentScroll.postDelayed(selectNearbyTranslations, NEARBY_TRANSLATION_DELAY_MS);
        }
    }

    private void selectNearbyTranslations() {
        ScrollView scroll = contentScroll;
        if (scroll == null || !scroll.hasWindowFocus() || pendingPost != null || pendingScroll >= 0) return;
        List<View> cards = new ArrayList<>();
        int top = scroll.getScrollY();
        int bottom = top + scroll.getHeight();
        int midpoint = top + scroll.getHeight() / 2;
        int anchor = -1;
        int nearest = Integer.MAX_VALUE;
        for (View card : postCards.values()) {
            if (!card.isAttachedToWindow() || card.getHeight() == 0) continue;
            Rect bounds = postBounds(scroll, card);
            int distance = Math.max(0, Math.max(bounds.top - midpoint, midpoint - bounds.bottom));
            if (bounds.bottom > top && bounds.top < bottom && distance < nearest) {
                nearest = distance;
                anchor = cards.size();
            }
            cards.add(card);
        }
        if (anchor < 0 || preloadPaused || asr.lowMemory || activity.isSystemMemoryLow()) {
            stopPrefetch();
            return;
        }
        enqueueNearbyTranslation(cards, anchor);
        enqueueNearbyTranslation(cards, anchor + scrollDirection);
        enqueueNearbyTranslation(cards, anchor - scrollDirection);
        PostTranslationControls visible = translationControls.get(cards.get(anchor));
        if (prefetchingPost != null && (!nearbyTranslations.contains(prefetchingPost)
                || (visible != null && visible != prefetchingPost && visible.canPrefetch()
                && activity.offlineModels().readyForTranslation(visible.model())))) {
            stopPrefetch();
        }
        translateNextNearbyPost();
    }

    private void enqueueNearbyTranslation(List<View> cards, int index) {
        if (index < 0 || index >= cards.size()) return;
        PostTranslationControls candidate = translationControls.get(cards.get(index));
        if (candidate != null) nearbyTranslations.add(candidate);
    }

    private void translateNextNearbyPost() {
        if (requestedTranslations != 0 || prefetchingTranslation != null) return;
        if (preloadPaused || asr.lowMemory || asr.state == TelegramModelState.LOADING
                || contentScroll == null || !contentScroll.hasWindowFocus() || activity.isSystemMemoryLow()) {
            nearbyTranslations.clear();
            return;
        }
        while (!nearbyTranslations.isEmpty()) {
            PostTranslationControls next = nearbyTranslations.remove();
            if (!next.canPrefetch()) continue;
            M2mModelStore model = next.model();
            if (!activity.offlineModels().readyForTranslation(model)) continue;
            prefetchingPost = next;
            TelegramPostTranslation.Job job = postTranslation.translate(next.post.url, next.post.text,
                    next.source, next.target, model);
            prefetchingTranslation = job;
            job.task().addOnCompleteListener(result -> {
                if (prefetchingTranslation != job) return;
                // A fallback or oversized result may have no entry under the requested model.
                // Do not submit the same card again on every idle/scroll callback.
                next.suppressPrefetch = true;
                prefetchingPost = null;
                prefetchingTranslation = null;
                translateNextNearbyPost();
            });
            return;
        }
    }

    private void stopPrefetch() {
        postTranslation.cancel(prefetchingTranslation);
        prefetchingTranslation = null;
        prefetchingPost = null;
    }

    private Button addPostMenu(LinearLayout header, TelegramLink link, boolean canShareFile,
                               boolean canDownload, boolean canVerify, PostTranslationControls translation) {
        Button menu = new Button(activity);
        menu.setText("⋯");
        menu.setTextSize(22);
        menu.setTextColor(PlayerAppearance.color(activity, android.R.attr.textColorPrimary));
        menu.setBackground(null);
        menu.setStateListAnimator(null);
        menu.setPadding(0, 0, 0, 0);
        menu.setGravity(android.view.Gravity.CENTER);
        menu.setContentDescription(activity.ui("telegram.post_options"));
        menu.setOnClickListener(view -> {
            android.widget.PopupMenu popup = new android.widget.PopupMenu(activity, view);
            if (translation != null && translation.source != null) {
                translation.addOptions(popup.getMenu());
                popup.getMenu().add(activity.ui("telegram.change_source")).setEnabled(!translation.busy)
                        .setOnMenuItemClickListener(item -> {
                            translation.chooseSource();
                            return true;
                        });
            }
            boolean canRequestSave = connected() && (canDownload || canVerify);
            if (saved(link) != null || canRequestSave) {
                popup.getMenu().add(activity.ui("telegram.open_main_player")).setOnMenuItemClickListener(item -> {
                    openInMainPlayer(link, canRequestSave);
                    return true;
                });
            }
            if (canDownload) popup.getMenu().add(activity.ui("player.download_video")).setOnMenuItemClickListener(item -> {
                startDownload(link);
                return true;
            });
            File file = canShareFile ? saved(link) : null;
            if (file != null) popup.getMenu().add(activity.ui("telegram.share_video")).setOnMenuItemClickListener(item -> {
                shareSavedVideo(file);
                return true;
            });
            popup.getMenu().add(activity.ui("telegram.share_original")).setOnMenuItemClickListener(item -> {
                android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, link.url.toString());
                launchShareSheet(send, activity.ui("telegram.share_original"));
                return true;
            });
            if (canVerify && connected() && session.get() instanceof TdJsonTelegramSessionClient) {
                popup.getMenu().add(activity.ui("telegram.check_save")).setOnMenuItemClickListener(item -> {
                    int request = generation;
                    TdJsonTelegramSessionClient client = (TdJsonTelegramSessionClient) session.get();
                    client.checkSavePermission(link, allowed -> {
                        if (!valid(request) || session.get() != client) return;
                        AlertDialog.Builder result = new PlayerAppearance.DialogBuilder(activity, settings)
                                .setTitle(activity.ui("telegram.save_permission")).setNegativeButton(activity.ui("common.close"), null);
                        if (allowed) result.setPositiveButton(activity.ui("player.download_video"),
                                (d, w) -> startDownload(link));
                        else result.setMessage(activity.ui("telegram.save_unconfirmed"));
                        result.show();
                    });
                    return true;
                });
            }
            popup.getMenu().add(activity.ui("telegram.view_original_post")).setOnMenuItemClickListener(item -> {
                activity.openTelegramPost(link.source.url);
                return true;
            });
            popup.show();
        });
        header.addView(menu, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return menu;
    }

    private void openInMainPlayer(TelegramLink link, boolean canRequestSave) {
        String key = link.url.toString();
        long currentPosition = playback != null && key.equals(playback.postUrl)
                ? playback.position.getAsLong() : -1;
        TelegramPlaybackHandoff handoff = new TelegramPlaybackHandoff(currentPosition,
                playbackPositions.getOrDefault(key, -1L), (file, position) -> {
            dismiss();
            activity.openSavedVideo(file, position);
        });
        File existing = saved(link);
        if (existing != null) {
            handoff.open(existing);
            return;
        }
        if (!canRequestSave) {
            new PlayerAppearance.DialogBuilder(activity, settings).setTitle(activity.ui("telegram.open_main_player"))
                    .setMessage(activity.ui("telegram.save_not_allowed"))
                    .setPositiveButton(activity.ui("common.close"), null).show();
            return;
        }
        int request = generation;
        activity.saveTelegramForPlayback(link.source, (file, error) -> {
            if (!valid(request)) return;
            if (file != null) {
                handoff.open(file);
            } else {
                new PlayerAppearance.DialogBuilder(activity, settings).setTitle(activity.ui("telegram.video_open_failed"))
                        .setMessage(activity.displayFailure(error)).setNegativeButton(activity.ui("common.close"), null)
                        .setPositiveButton(activity.ui("telegram.open_external"), (dialog, which) ->
                                activity.openTelegramPost(link.source.url)).show();
            }
        });
    }

    private void addTelegramFallback(LinearLayout container, TelegramLink link) {
        action(container, activity.ui("telegram.open_external"), () -> activity.openTelegramPost(link.source.url));
    }

    private Button addTelegramOpenActions(LinearLayout container, String title, TelegramLink link, Runnable open) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        Button inPlayer = actionButton(title, true, open);
        Button inTelegram = actionButton(activity.ui("telegram.open_external"), false,
                () -> activity.openTelegramPost(link.source.url));
        inPlayer.setMaxLines(2);
        inTelegram.setMaxLines(2);
        row.addView(inPlayer, new LinearLayout.LayoutParams(0, -1, 2));
        LinearLayout.LayoutParams externalParams = new LinearLayout.LayoutParams(0, -1, 3);
        PlayerAppearance.spaceControls(row);
        row.addView(inTelegram, externalParams);
        container.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return inPlayer;
    }

    private void shareSavedVideo(File file) {
        try {
            if (!file.isFile() || !store.directory().getCanonicalFile().equals(file.getCanonicalFile().getParentFile())) {
                Toast.makeText(activity, activity.ui("telegram.saved_unavailable"), Toast.LENGTH_SHORT).show();
                return;
            }
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".transcript-exports", file);
            String filename = file.getName();
            int separator = filename.lastIndexOf('.');
            String extension = separator < 0 ? "" : filename.substring(separator + 1).toLowerCase(Locale.ROOT);
            String mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
            android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType(mime != null && mime.startsWith("video/") ? mime : "video/*")
                    .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(android.content.ClipData.newRawUri(filename, uri));
            launchShareSheet(send, activity.ui("telegram.share_video"));
        } catch (java.io.IOException | IllegalArgumentException error) {
            Toast.makeText(activity, activity.ui("telegram.share_failed"), Toast.LENGTH_SHORT).show();
        }
    }

    private void launchShareSheet(android.content.Intent send, String title) {
        try {
            activity.startActivity(android.content.Intent.createChooser(send, title));
        } catch (android.content.ActivityNotFoundException error) {
            Toast.makeText(activity, activity.ui("telegram.no_share_app"), Toast.LENGTH_SHORT).show();
        }
    }

    private final class InlinePlayback {
        final android.widget.FrameLayout frame;
        final View cover;
        final LinearLayout layout = column();
        final Button closeButton = new Button(activity);
        Runnable pause = () -> {};
        Runnable release = () -> {};
        String postUrl;
        java.util.function.LongSupplier position = () -> -1;
        android.app.Dialog fullscreen;
        Runnable exitFullscreen;
        Integer previousOrientation;

        InlinePlayback(android.widget.FrameLayout frame) {
            this.frame = frame;
            cover = frame.getChildAt(0);
        }

        boolean visible() {
            return fullscreen != null || (frame.isShown() && frame.getGlobalVisibleRect(new android.graphics.Rect()));
        }

        void checkVisibility() {
            if (!visible()) pause.run();
        }
    }

    private InlinePlayback beginInlinePlayback(android.widget.FrameLayout frame) {
        stopPostSpeech();
        stopInlinePlayback();
        InlinePlayback inline = new InlinePlayback(frame);
        playback = inline;
        inline.cover.setVisibility(View.GONE);
        frame.addView(inline.layout, new android.widget.FrameLayout.LayoutParams(-1, -2));
        Button close = inline.closeButton;
        close.setText("×");
        close.setTextSize(22);
        close.setTextColor(android.graphics.Color.WHITE);
        close.setContentDescription(activity.ui("player.close_player"));
        close.setGravity(android.view.Gravity.CENTER);
        close.setPadding(0, 0, 0, 0);
        close.setStateListAnimator(null);
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        background.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        background.setColor(0xB0000000);
        close.setBackground(background);
        close.setOnClickListener(view -> stopInlinePlayback());
        frame.addView(close, new android.widget.FrameLayout.LayoutParams(dp(48), dp(48),
                android.view.Gravity.TOP | android.view.Gravity.END));
        return inline;
    }

    void stopInlinePlayback() {
        InlinePlayback previous = playback;
        playback = null;
        if (previous == null) return;
        closeFullscreen(previous);
        previous.release.run();
        previous.frame.removeView(previous.layout);
        previous.frame.removeView(previous.closeButton);
        previous.cover.setVisibility(View.VISIBLE);
        if (previous.previousOrientation != null) {
            activity.setRequestedOrientation(previous.previousOrientation);
        }
    }

    private void rotateVideo(InlinePlayback inline) {
        if (playback != inline) return;
        if (inline.previousOrientation == null) inline.previousOrientation = activity.getRequestedOrientation();
        activity.toggleVideoOrientation();
    }

    private void openFullscreen(InlinePlayback inline, View view, Runnable onExit) {
        android.app.Dialog dialog = new android.app.Dialog(activity,
                android.R.style.Theme_Material_NoActionBar_Fullscreen);
        inline.fullscreen = dialog;
        inline.exitFullscreen = onExit;
        dialog.setContentView(view, new android.view.ViewGroup.LayoutParams(-1, -1));
        if (this.dialog != null && this.dialog.getWindow() != null && dialog.getWindow() != null) {
            int secure = android.view.WindowManager.LayoutParams.FLAG_SECURE;
            if ((this.dialog.getWindow().getAttributes().flags & secure) != 0) {
                dialog.getWindow().addFlags(secure);
            }
        }
        dialog.setOnDismissListener(ignored -> {
            if (inline.fullscreen == dialog) closeFullscreen(inline);
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(-1, -1);
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void closeFullscreen(InlinePlayback inline) {
        android.app.Dialog fullscreen = inline.fullscreen;
        if (fullscreen == null) return;
        inline.fullscreen = null;
        Runnable exit = inline.exitFullscreen;
        inline.exitFullscreen = null;
        fullscreen.dismiss();
        exit.run();
    }

    private void toggleOnlineFullscreen(InlinePlayback inline, OnlinePlayerView surface) {
        if (inline.fullscreen != null) {
            closeFullscreen(inline);
            return;
        }
        android.widget.FrameLayout host = new android.widget.FrameLayout(activity);
        Runnable restore = surface.moveTo(host);
        openFullscreen(inline, host, () -> {
            restore.run();
            inline.checkVisibility();
        });
    }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private void showNativePlayer(android.widget.FrameLayout frame, File file, TelegramLink link, String page) {
        InlinePlayback inline = beginInlinePlayback(frame);
        LinearLayout layout = inline.layout;
        android.view.Window playbackWindow = file == null && dialog != null ? dialog.getWindow() : null;
        int secureFlag = android.view.WindowManager.LayoutParams.FLAG_SECURE;
        boolean addedSecureFlag = playbackWindow != null && (playbackWindow.getAttributes().flags & secureFlag) == 0;
        if (addedSecureFlag) playbackWindow.addFlags(secureFlag);
        LinearLayout status = column();
        layout.addView(status);
        StreamingCaptions captions = activity.newStreamingCaptions();
        captions.useTelegramRecognition(asr);
        if (file == null) captions.secureTranscript();
        androidx.media3.exoplayer.ExoPlayer player = VideoPlayback.build(new androidx.media3.exoplayer.ExoPlayer.Builder(
                activity, new StreamingPcmRenderers(activity, captions)));
        OnlinePlayerView surface = new OnlinePlayerView(activity, player, captions, settings,
                () -> {
                    if (inline.fullscreen != null) closeFullscreen(inline);
                    else stopInlinePlayback();
                }, view -> toggleOnlineFullscreen(inline, view));
        inline.closeButton.setVisibility(View.GONE);
        addInlineMedia(layout, surface, () -> {
            androidx.media3.common.VideoSize size = player.getVideoSize();
            return size.width > 0 && size.height > 0
                    ? size.width * size.pixelWidthHeightRatio / size.height : 16f / 9f;
        }, 244);
        captions.attach(player, surface.video);
        layout.addView(captions.controls());
        surface.action("player.rotate", () -> rotateVideo(inline));
        surface.sourceInfo(file == null ? activity.ui("file_info.telegram") : file.getName(),
                activity.ui("file_info.telegram"), link.url.toString());
        if (file != null) surface.action("telegram.share_video", () -> shareSavedVideo(file));
        inline.postUrl = link.url.toString();
        inline.position = () -> player.getCurrentMediaItem() == null ? -1 : player.getCurrentPosition();
        class Playback implements androidx.media3.common.Player.Listener {
            @Override public void onVideoSizeChanged(androidx.media3.common.VideoSize size) {
                surface.requestLayout();
            }

            Runnable cancel;
            TelegramSessionClient.VideoStream stream;
            private volatile int loadAttempt;

            void savePosition() {
                if (player.getCurrentMediaItem() != null) {
                    playbackPositions.put(link.url.toString(), player.getCurrentPosition());
                }
            }

            void cancelLoad() {
                loadAttempt++;
                if (cancel != null) {
                    cancel.run();
                    cancel = null;
                }
                closeStream();
            }

            void load() {
                cancelLoad();
                status.removeAllViews();
                surface.connecting();
                if (file != null) {
                    open(android.net.Uri.fromFile(file));
                    return;
                }
                TelegramSessionClient client = session.get();
                if (client != null && connected() && client.isNativeAvailable()) {
                    openTelegramStream(client);
                    return;
                }
                failure(activity.ui("telegram.connect_to_prepare"));
            }

            void openTelegramStream(TelegramSessionClient client) {
                int attempt = loadAttempt;
                client.openMessageVideoStream(link.url.toString(), new TelegramSessionClient.VideoStreamResult() {
                    @Override public boolean isCancelled() { return playback != inline || attempt != loadAttempt; }

                    @Override public void opened(TelegramSessionClient.VideoStream source) {
                        if (isCancelled() || session.get() != client || !connected()) {
                            source.close();
                            return;
                        }
                        stream = source;
                        var item = androidx.media3.common.MediaItem.fromUri("telegram-video://post");
                        var factory = new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
                                source.dataSourceFactory());
                        // TDLib tracks the download offset and limit once per file.
                        startPlayback(() -> factory.createMediaSource(item), false);
                    }

                    @Override public void finished(String path, String error) {
                        if (!isCancelled()) failure(error == null ? activity.ui("telegram.viewer_failed") : error);
                    }
                });
            }

            void export() {
                activity.showOnlineVideoExport(player, captions, (cancelled, ready, failure, cleanup) -> {
                    TelegramSessionClient client = session.get();
                    if (client == null || !connected()) {
                        failure.accept(activity.ui("telegram.sign_in_required"));
                        return;
                    }
                    savePosition();
                    player.stop();
                    cancelLoad();
                    status.removeAllViews();
                    java.util.concurrent.atomic.AtomicReference<TelegramSessionClient.VideoStream> exportStream =
                            new java.util.concurrent.atomic.AtomicReference<>();
                    cleanup.accept(() -> {
                        TelegramSessionClient.VideoStream exportSource = exportStream.getAndSet(null);
                        if (exportSource != null) exportSource.close();
                        if (playback == inline) {
                            surface.failed(activity.ui("player.play_video"), this::load);
                        }
                    });
                    client.openMessageVideoStreamForExport(link.url.toString(), new TelegramSessionClient.VideoStreamResult() {
                        @Override public boolean isCancelled() { return cancelled.getAsBoolean(); }

                        @Override public void opened(TelegramSessionClient.VideoStream source) {
                            if (isCancelled() || session.get() != client || !connected()) {
                                source.close();
                                if (!isCancelled()) failure.accept(activity.ui("telegram.session_closed"));
                                return;
                            }
                            exportStream.set(source);
                            var factory = new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
                                    source.dataSourceFactory());
                            ready.accept(factory.createMediaSource(androidx.media3.common.MediaItem
                                    .fromUri("telegram-video://post")));
                        }

                        @Override public void finished(String path, String error) {
                            if (!isCancelled()) failure.accept(activity.displayFailure(error));
                        }
                    });
                });
            }

            void closeStream() {
                if (stream == null) return;
                stream.close();
                stream = null;
            }

            void prepareTelegramFile(TelegramSessionClient client) {
                cancelLoad();
                int attempt = loadAttempt;
                TelegramSessionClient.MessageVideoResult transfer = new TelegramSessionClient.MessageVideoResult() {
                    @Override public boolean isCancelled() { return playback != inline || attempt != loadAttempt; }

                    @Override public void progress(long bytes, long total) {
                        if (isCancelled() || total <= 0) return;
                        status.removeAllViews();
                        label(status, activity.ui("telegram.preparing_video_progress", "percent",
                                Integer.toString(Math.min(100, (int) (100.0 * bytes / total)))));
                    }

                    @Override public void finished(String path, String error) {
                        if (isCancelled()) return;
                        cancel = null;
                        if (error != null) {
                            failure(error);
                            return;
                        }
                        File cached = path == null ? null : new File(path);
                        if (session.get() != client || !connected() || cached == null || !cached.isFile()) {
                            failure(activity.ui("telegram.video_not_ready"));
                            return;
                        }
                        open(android.net.Uri.fromFile(cached));
                    }
                };
                cancel = () -> client.cancelMessageVideo(transfer);
                client.prepareMessageVideoForPlayback(link.url.toString(), transfer);
            }

            void open(android.net.Uri uri) {
                var item = androidx.media3.common.MediaItem.fromUri(uri);
                var factory = new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(activity);
                startPlayback(() -> factory.createMediaSource(item), true);
            }

            void startPlayback(java.util.function.Supplier<androidx.media3.exoplayer.source.MediaSource> source,
                               boolean allowConcurrentReads) {
                int attempt = loadAttempt;
                captions.start(source, playbackPositions.getOrDefault(link.url.toString(), 0L), allowConcurrentReads, () ->
                        layout.post(() -> {
                            if (playback == inline && attempt == loadAttempt && inline.visible() && !reading) {
                                player.play();
                            }
                        }));
            }

            void failure(String reason) {
                status.removeAllViews();
                surface.failed(activity.displayFailure(reason),
                        TelegramSessionClient.isSavePermissionError(reason) ? null : this::load);
                addTelegramFallback(status, link);
                if (page != null && !unavailableEmbeds.containsKey(link.url.toString())) action(status, activity.ui("telegram.try_viewer"), () -> {
                    showEmbeddedPlayer(frame, link, page, true);
                });
            }

            @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                if (playWhenReady && playback == inline && reading) stopPostSpeech();
            }

            @Override public void onPlaybackStateChanged(int state) {
                if (playback == inline && state == androidx.media3.common.Player.STATE_READY) {
                    status.removeAllViews();
                }
            }

            @Override public void onPlayerError(androidx.media3.common.PlaybackException error) {
                if (playback != inline) return;
                boolean streaming = stream != null;
                savePosition();
                cancelLoad();
                failure(activity.ui("telegram.viewer_failed"));
                TelegramSessionClient client = session.get();
                if (streaming && client != null && connected()) {
                    action(status, activity.ui("telegram.buffer_full_video"), () -> {
                        if (session.get() != client || !connected()) {
                            failure(activity.ui("telegram.connect_to_prepare"));
                            return;
                        }
                        status.removeAllViews();
                        surface.connecting();
                        prepareTelegramFile(client);
                    });
                }
            }
        }
        Playback media = new Playback();
        player.addListener(media);
        surface.action("export.title", media::export);
        inline.pause = player::pause;
        inline.release = () -> {
            media.savePosition();
            media.cancelLoad();
            captions.close();
            surface.release();
            player.release();
            if (addedSecureFlag) playbackWindow.clearFlags(secureFlag);
        };
        media.load();
    }

    private void showEmbeddedPlayer(android.widget.FrameLayout frame, TelegramLink link, String page,
                                    boolean hasNativeOption) {
        InlinePlayback inline = beginInlinePlayback(frame);
        LinearLayout layout = inline.layout;
        android.webkit.WebView web;
        try {
            web = new android.webkit.WebView(activity);
        } catch (RuntimeException error) {
            label(layout, activity.ui("telegram.viewer_start_failed"));
            addTelegramFallback(layout, link);
            action(layout, activity.ui("common.retry"), () -> showEmbeddedPlayer(frame, link, page, hasNativeOption));
            return;
        }
        android.webkit.WebSettings options = web.getSettings();
        options.setJavaScriptEnabled(true);
        options.setAllowFileAccess(false);
        options.setAllowContentAccess(false);
        options.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        options.setCacheMode(android.webkit.WebSettings.LOAD_NO_CACHE);
        options.setMediaPlaybackRequiresUserGesture(true);
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setDownloadListener((url, agent, disposition, mime, size) -> { });
        LinearLayout status = column();
        layout.addView(status);
        addInlineMedia(layout, web, () -> 16f / 9f);
        Runnable load = () -> {
            status.removeAllViews();
            label(status, activity.ui("telegram.viewer_opening"));
            web.setVisibility(View.VISIBLE);
            web.loadUrl(page);
        };
        web.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override public void onShowCustomView(View view, CustomViewCallback callback) {
                if (playback != inline || inline.fullscreen != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                android.widget.FrameLayout container = new android.widget.FrameLayout(activity);
                container.setBackgroundColor(android.graphics.Color.BLACK);
                container.addView(view, new android.widget.FrameLayout.LayoutParams(-1, -1));
                android.widget.ImageButton rotate = new android.widget.ImageButton(activity);
                rotate.setImageResource(R.drawable.ic_control_rotate);
                rotate.setContentDescription(activity.ui("player.rotate"));
                PlayerAppearance.styleVideoControl(rotate, settings);
                rotate.setOnClickListener(button -> rotateVideo(inline));
                container.addView(rotate, new android.widget.FrameLayout.LayoutParams(dp(48), dp(48),
                        android.view.Gravity.TOP | android.view.Gravity.END));
                openFullscreen(inline, container, () -> {
                    container.removeView(view);
                    callback.onCustomViewHidden();
                });
            }

            @Override public void onHideCustomView() {
                closeFullscreen(inline);
            }
        });
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public boolean onRenderProcessGone(android.webkit.WebView view,
                    android.webkit.RenderProcessGoneDetail detail) {
                closeFullscreen(inline);
                if (view.getParent() == layout) {
                    layout.removeView(view);
                    view.destroy();
                }
                if (playback == inline) {
                    inline.pause = () -> stopInlinePlayback();
                    inline.release = () -> {};
                    status.removeAllViews();
                    label(status, activity.ui("telegram.viewer_stopped"));
                    addTelegramFallback(status, link);
                    action(status, activity.ui("common.retry"), () -> showEmbeddedPlayer(frame, link, page, hasNativeOption));
                }
                return true;
            }

            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view,
                    android.webkit.WebResourceRequest request) {
                if (page.equals(request.getUrl().toString())) return false;
                if (request.isForMainFrame() && request.isRedirect()) unavailable();
                return true;
            }

            private void unavailable() {
                unavailable(activity.ui("telegram.video_not_playable"));
            }

            private void unavailable(String message) {
                if (playback != inline) return;
                unavailableEmbeds.put(link.url.toString(), message);
                frame.post(() -> {
                    if (playback != inline) return;
                    stopInlinePlayback();
                    // A card with native playback keeps its independent play action.
                    if (!hasNativeOption) {
                        android.widget.FrameLayout preview = (android.widget.FrameLayout) inline.cover;
                        preview.getChildAt(0).setOnClickListener(null);
                        preview.getChildAt(0).setClickable(false);
                        preview.getChildAt(0).setContentDescription(null);
                        if (preview.getChildCount() > 1) preview.removeViewAt(1);
                    }
                    if (frame.getParent() instanceof LinearLayout) {
                        LinearLayout card = (LinearLayout) frame.getParent();
                        LinearLayout fallback = column();
                        label(fallback, message);
                        addTelegramFallback(fallback, link);
                        card.addView(fallback, card.indexOfChild(frame) + 1);
                    }
                });
            }

            @Override public void onPageFinished(android.webkit.WebView view, String url) {
                if (playback != inline || view.getParent() != layout || !page.equals(url)
                        || web.getVisibility() != View.VISIBLE) return;
                view.evaluateJavascript(
                        "(function(){"
                        + "var error=document.querySelector('.tgme_widget_message_error,.tgme_widget_message_error_text');"
                        + "var text=error ? error.innerText : document.body && document.body.innerText;"
                        + "return !!text && /^this channel can['’]t be displayed because it was used to spread pornographic content\\.?$/i"
                        + ".test(text.trim().replace(/\\s+/g,' '));"
                        + "})()", blocked -> {
                            if (playback != inline || view.getParent() != layout || web.getVisibility() != View.VISIBLE
                                    || !page.equals(view.getUrl())) return;
                            if ("true".equals(blocked)) {
                                unavailable(activity.ui("telegram.viewer_blocked"));
                            } else {
                                status.removeAllViews();
                            }
                        });
            }

            private void retry() {
                if (playback != inline) return;
                web.setVisibility(View.GONE);
                status.removeAllViews();
                label(status, activity.ui("telegram.viewer_load_failed"));
                addTelegramFallback(status, link);
                action(status, activity.ui("common.retry"), load);
            }

            @Override public void onReceivedError(android.webkit.WebView view,
                    android.webkit.WebResourceRequest request, android.webkit.WebResourceError error) {
                if (request.isForMainFrame()) retry();
            }

            @Override public void onReceivedHttpError(android.webkit.WebView view,
                    android.webkit.WebResourceRequest request, android.webkit.WebResourceResponse response) {
                if (!request.isForMainFrame()) return;
                int code = response.getStatusCode();
                if (code == 401 || code == 403 || code == 404 || code == 410) unavailable();
                else retry();
            }
        });
        inline.pause = () -> stopInlinePlayback();
        inline.release = () -> {
            if (web.getParent() != layout) return;
            web.stopLoading();
            web.onPause();
            layout.removeView(web);
            web.destroy();
        };
        load.run();
    }

    private void postText(LinearLayout card, TelegramPublicContent.Post post, PostTranslationControls translation) {
        TextView content = new TextView(activity);
        content.setTextSize(settings.textSize(15));
        content.setTextIsSelectable(true);
        setPostText(content, post.text, post.links);
        content.setMaxLines(expandedPosts.contains(post.url) ? Integer.MAX_VALUE : 6);
        content.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.addView(content, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(activity);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        Button expand = postTextAction();
        expand.setText(content.getMaxLines() == 6 ? activity.ui("common.show_more") : activity.ui("common.collapse"));
        expand.setPadding(0, 0, dp(12), 0);
        expand.setVisibility(View.GONE);
        expand.setOnClickListener(view -> {
            boolean collapsed = content.getMaxLines() == 6;
            if (collapsed) expandedPosts.add(post.url);
            else expandedPosts.remove(post.url);
            content.setMaxLines(collapsed ? Integer.MAX_VALUE : 6);
            expand.setText(collapsed ? activity.ui("common.collapse") : activity.ui("common.show_more"));
        });
        row.addView(expand, new LinearLayout.LayoutParams(-2, -2));
        if (translation != null) {
            translation.content = content;
            android.widget.ImageButton voice = new android.widget.ImageButton(activity);
            translation.voice = voice;
            android.util.TypedValue ripple = new android.util.TypedValue();
            if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
                voice.setBackgroundResource(ripple.resourceId);
            }
            voice.setImageTintList(PlayerAppearance.IconRole.ACCENT.tint(activity));
            voice.setScaleType(ImageView.ScaleType.CENTER);
            voice.setEnabled(false);
            voice.setOnClickListener(view -> togglePostSpeech(translation));
            translation.updateVoice();
            translation.action = postTextAction();
            translation.action.setVisibility(View.GONE);
            android.widget.FrameLayout translationSlot = new android.widget.FrameLayout(activity);
            translationSlot.addView(translation.action, new android.widget.FrameLayout.LayoutParams(
                    -2, -2, android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL));
            row.addView(translationSlot, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(voice, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        if (translation != null) {
            translation.translationError = new TextView(activity);
            translation.translationError.setText(activity.ui("telegram.translation_failed"));
            translation.translationError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            translation.translationError.setVisibility(View.GONE);
            card.addView(translation.translationError, new LinearLayout.LayoutParams(-1, -2));
            translation.speechStatus = new TextView(activity);
            translation.speechStatus.setVisibility(View.GONE);
            card.addView(translation.speechStatus, new LinearLayout.LayoutParams(-1, -2));
            translation.originalLinks = new TextView(activity);
            translation.originalLinks.setTextSize(settings.textSize(15));
            translation.originalLinks.setPadding(0, 0, 0, dp(8));
            translation.originalLinks.setVisibility(View.GONE);
            card.addView(translation.originalLinks, new LinearLayout.LayoutParams(-1, -2));
        }
        content.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            android.text.Layout layout = content.getLayout();
            int lines = layout == null ? 0 : layout.getLineCount();
            boolean expandable = lines > 6 || (lines > 0 && layout.getEllipsisCount(lines - 1) > 0);
            expand.setVisibility(expandable ? View.VISIBLE : View.GONE);
        });

        if (translation != null) translation.initialize();
    }

    private void togglePostSpeech(PostTranslationControls post) {
        if (!valid(post.request)) return;
        if (readingPost == post && reading) {
            reading = false;
            postSpeech.stop();
            post.updateVoice();
            post.showSpeechStatus(speechProgress("telegram.speech_paused"));
            return;
        }
        if (readingPost != post) {
            stopPostSpeech();
            if (post.speechLanguage() == null) {
                post.chooseSource(false);
                return;
            }
            sentences = TelegramSpeechText.sentences(post.content.getText().toString(),
                    Locale.forLanguageTag(post.speechLanguage()),
                    android.speech.tts.TextToSpeech.getMaxSpeechInputLength());
            if (sentences.isEmpty()) return;
            readingPost = post;
            String key = post.speechFingerprint();
            sentenceIndex = post.post.url.equals(speechPost) && key.equals(speechKey)
                    && savedSentence >= 0 && savedSentence < sentences.size() ? savedSentence : 0;
        }
        if (playback != null) playback.pause.run();
        reading = true;
        post.updateVoice();
        if (postSpeech == null) {
            postSpeech = new CueSpeech(activity, this::postSpeechFailed, () -> {}, () -> {
                speechInitialized = true;
                speakPostSentence();
            });
        }
        if (speechInitialized) speakPostSentence();
        else post.showSpeechStatus(activity.ui("voice.initializing"));
    }

    private String speechProgress(String key) {
        return activity.ui(key, "current", String.valueOf(sentenceIndex + 1),
                "total", String.valueOf(sentences.size()));
    }

    private void speakPostSentence() {
        if (!reading || readingPost == null) return;
        PostTranslationControls post = readingPost;
        String language = post.speechLanguage();
        if (!postSpeech.supports(language)) {
            String name = Locale.forLanguageTag(language).getDisplayLanguage();
            String message = activity.ui("telegram.speech_voice_missing", "language", name);
            postSpeechFailed(message);
            new PlayerAppearance.DialogBuilder(activity, settings).setMessage(message)
                    .setPositiveButton(activity.ui("settings.open_voice"), (dialog, which) -> activity.openVoiceDataSettings())
                    .setNegativeButton(activity.ui("common.close"), null).show();
            return;
        }
        post.showSpeechStatus(speechProgress("telegram.speech_progress"));
        speechPost = post.post.url;
        speechKey = post.speechFingerprint();
        savedSentence = sentenceIndex;
        saveReadingPosition();
        String voice = AppSettings.voice(activity, Locale.forLanguageTag(language).getLanguage());
        if (voice.isEmpty()) {
            List<android.speech.tts.Voice> available = postSpeech.voices(language);
            if (!available.isEmpty() && !available.get(0).isNetworkConnectionRequired()) {
                voice = available.get(0).getName();
            }
        }
        String utterance = sentences.get(sentenceIndex);
        String speechTag = Locale.forLanguageTag(language).getLanguage();
        if ("vi".equals(speechTag) || "en".equals(speechTag) || "ja".equals(speechTag) || "ko".equals(speechTag)) {
            String restored = "vi".equals(speechTag) ? VietnameseSpeechFormatter.format(utterance, 0)
                        : "en".equals(speechTag) ? EnglishPunctuationRestorer.restore(utterance)
                    : "ko".equals(speechTag) ? KoreanPunctuationRestorer.restore(utterance,
                    sentenceIndex + 1 < sentences.size() && KoreanDialogueDetector.answerAt(sentences.get(sentenceIndex + 1), 0))
                    : JapanesePunctuationRestorer.restore(utterance);
            if (restored.length() <= android.speech.tts.TextToSpeech.getMaxSpeechInputLength()) utterance = restored;
        }
        postSpeech.preview(utterance, language, settings.dubbingVolume / 100f,
                voice, () -> {
                    if (++sentenceIndex < sentences.size()) speakPostSentence();
                    else {
                        speechKey = "";
                        savedSentence = 0;
                        saveReadingPosition();
                        stopPostSpeech();
                    }
                });
    }

    private void postSpeechFailed(String message) {
        PostTranslationControls post = readingPost;
        stopPostSpeech();
        if (post != null) post.showSpeechStatus(message);
    }

    void stopPostSpeech() {
        PostTranslationControls post = readingPost;
        readingPost = null;
        reading = false;
        sentences = java.util.Collections.emptyList();
        if (postSpeech != null) postSpeech.stop();
        if (post != null) {
            post.updateVoice();
            post.showSpeechStatus("");
        }
    }

    private final class PostTranslationControls {
        private final TelegramPublicContent.Post post;
        private String target;
        private M2mModelStore chosen;
        private TelegramPostTranslation.Job job;
        private OfflineModels.M2mInstall waiting;
        private final Runnable installObserver = this::installationChanged;
        private boolean suppressPrefetch;
        private String displayed;
        private final int request;
        private final View card;
        private android.widget.ImageButton voice;
        private TextView speechStatus;
        private TextView translationError;
        private String speechSource;
        private String selectedSpeechLanguage;
        private boolean showingTranslation;
        private TextView content;
        private TextView originalLinks;
        private Button action;
        private Button menu;
        private String source;
        private boolean busy;

        PostTranslationControls(TelegramPublicContent.Post post, int request, View card) {
            this.post = post;
            String configuredTarget = TelegramPostTranslation.supportedCode(settings.targetLanguage);
            target = configuredTarget == null ? AppSettings.DEFAULT_TARGET_LANGUAGE : configuredTarget;
            this.request = request;
            this.card = card;
            card.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {}
                @Override public void onViewDetachedFromWindow(View view) {
                    stop();
                    if (readingPost == PostTranslationControls.this) stopPostSpeech();
                }
            });
        }

        String speechLanguage() {
            if (showingTranslation) return target;
            if (selectedSpeechLanguage != null) return selectedSpeechLanguage;
            return source == null ? speechSource : source;
        }

        String speechFingerprint() {
            return TelegramPostTranslation.fingerprint(speechLanguage() + "\n" + showingTranslation
                    + "\n" + post.text + "\n" + content.getText());
        }

        void updateVoice() {
            boolean active = readingPost == this;
            voice.setImageResource(active
                    ? reading ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play
                    : R.drawable.ic_control_voice);
            String label = activity.ui(active
                    ? reading ? "telegram.speech_pause" : "telegram.speech_resume"
                    : "transcript.speak");
            voice.setContentDescription(label);
            voice.setTooltipText(label);
        }

        void showSpeechStatus(String message) {
            speechStatus.setText(message);
            speechStatus.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void initialize() {
            selectedSpeechLanguage = postTranslation.selectedSpeechLanguage(post.url, post.text);
            String selected = postTranslation.selectedSource(post.url, post.text);
            if (selected != null) {
                voice.setEnabled(true);
                setSource(selected);
                return;
            }
            detectingPostLanguages.add(post.url);
            postTranslation.identify(post.text).addOnCompleteListener(result -> {
                if (!valid(request)) return;
                detectingPostLanguages.remove(post.url);
                String detected = result.isSuccessful() ? result.getResult() : null;
                speechSource = "und".equals(detected) ? null : detected;
                voice.setEnabled(true);
                setSource(TelegramPostTranslation.supportedCode(speechSource));
                if (source != null) scheduleNearbyTranslations();
                if (post.url.equals(pendingPost)) card.requestLayout();
            });
        }

        private void setSource(String language) {
            source = language;
            if (source == null) {
                translatedPosts.remove(post.url);
                showAction(activity.ui("telegram.choose_translation"), this::chooseSource);
                return;
            }
            menu.setVisibility(View.VISIBLE);
            if (alreadyInTargetLanguage()) return;
            if (translatedPosts.contains(post.url)) {
                String cached = cached();
                if (cached != null) {
                    showTranslation(cached, true);
                    return;
                }
                translatedPosts.remove(post.url);
            }
            showAction(translateLabel(), this::beginTranslation);
        }

        void chooseSource() {
            chooseSource(true);
        }

        private void chooseSource(boolean translate) {
            if (busy || !valid(request)) return;
            List<String> languages = new ArrayList<>(
                    M2mModelStore.languages());
            languages.sort((a, b) -> activity.languageName(a).compareToIgnoreCase(activity.languageName(b)));
            String[] names = languages.stream().map(activity::languageName).toArray(String[]::new);
            postLanguageDialog = new PlayerAppearance.DialogBuilder(activity, settings)
                    .setTitle(activity.ui("telegram.choose_source"))
                    .setSingleChoiceItems(names, languages.indexOf(translate ? source : speechLanguage()), (picker, which) -> {
                        picker.dismiss();
                        if (!valid(request)) return;
                        if (!translate) {
                            selectedSpeechLanguage = languages.get(which);
                            postTranslation.selectSpeechLanguage(post.url, post.text, selectedSpeechLanguage);
                            togglePostSpeech(this);
                            return;
                        }
                        if (readingPost == this) stopPostSpeech();
                        showSpeechStatus("");
                        showingTranslation = false;
                        stop();
                        source = languages.get(which);
                        postTranslation.selectSource(post.url, post.text, source);
                        menu.setVisibility(View.VISIBLE);
                        translatedPosts.remove(post.url);
                        setPostText(content, post.text, post.links);
                        originalLinks.setVisibility(View.GONE);
                        beginTranslation();
                    }).setNegativeButton(activity.ui("common.cancel"), null).create();
            postLanguageDialog.setOnDismissListener(picker -> {
                if (postLanguageDialog == picker) postLanguageDialog = null;
            });
            PlayerAppearance.showDialog(postLanguageDialog, settings);
        }

        private String translateLabel() {
            return activity.ui("telegram.translate_to_language", "language", activity.languageName(target));
        }

        private boolean alreadyInTargetLanguage() {
            if (!target.equals(source)) return false;
            translatedPosts.remove(post.url);
            busy = false;
            postTranslationAction(action, activity.ui("telegram.already_in_language",
                    "language", activity.languageName(target)), null);
            return true;
        }

        private M2mModelStore model() {
            return chosen != null ? chosen : channelModel;
        }

        private String cached() {
            return postTranslation.cached(post.url, post.text, source, target, model());
        }

        private void option(android.view.Menu options, String key, Runnable run) {
            options.add(activity.ui(key)).setEnabled(!busy).setOnMenuItemClickListener(item -> {
                if (isCurrentTranslation() && !busy) run.run();
                return true;
            });
        }

        private void addOptions(android.view.Menu options) {
            if (!target.equals(source)) option(options, "transcript.retranslate", () -> restart(true));
            option(options, "transcript.target_language", () -> {
                List<String> codes = new ArrayList<>(M2mModelStore.languages());
                codes.sort((a, b) -> activity.languageName(a).compareToIgnoreCase(activity.languageName(b)));
                pick("transcript.target_language", codes.stream().map(activity::languageName).toArray(String[]::new),
                        codes.indexOf(target), index -> {
                            target = codes.get(index);
                            restart(false);
                        });
            });
            option(options, "transcript.translation_model", this::chooseModel);
            String value = showingTranslation ? displayed : cached();
            if (value == null) return;
            option(options, "telegram.copy_translation", () -> {
                ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
                if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                        activity.ui("telegram.copy_translation"), value));
            });
            option(options, "transcript.delete_translation", () -> {
                stop();
                postTranslation.delete(post.url);
                suppressPrefetch = true;
                original();
                setSource(source);
            });
        }

        private void chooseModel() {
            OfflineModels models = activity.offlineModels();
            M2mModelStore[] choices = models.translationModels().toArray(new M2mModelStore[0]);
            pick("transcript.translation_model", java.util.Arrays.stream(choices).map(choice -> choice.name).toArray(String[]::new),
                    java.util.Arrays.asList(choices).indexOf(model()), index -> {
                        chosen = choices[index];
                        restart(true);
                    });
        }

        private void pick(String title, String[] labels, int checked, java.util.function.IntConsumer accept) {
            postLanguageDialog = new PlayerAppearance.DialogBuilder(activity, settings)
                    .setTitle(activity.ui(title))
                    .setSingleChoiceItems(labels, checked, (dialog, index) -> {
                        dialog.dismiss();
                        if (isCurrentTranslation() && !busy) accept.accept(index);
                    }).setNegativeButton(activity.ui("common.cancel"), null).create();
            postLanguageDialog.setOnDismissListener(dialog -> {
                if (postLanguageDialog == dialog) postLanguageDialog = null;
            });
            PlayerAppearance.showDialog(postLanguageDialog, settings);
        }

        private void original() {
            if (readingPost == this) stopPostSpeech();
            translatedPosts.remove(post.url);
            showingTranslation = false;
            displayed = null;
            showSpeechStatus("");
            translationError.setVisibility(View.GONE);
            setPostText(content, post.text, post.links);
            originalLinks.setVisibility(View.GONE);
        }

        private void restart(boolean force) {
            stop();
            original();
            begin(force);
        }

        private void stop() {
            if (prefetchingPost == this) stopPrefetch();
            if (waiting != null) waiting.observers.remove(installObserver);
            waiting = null;
            action.removeCallbacks(translationClock);
            if (job != null && job.done > 0) original();
            postTranslation.cancel(job);
            job = null;
            busy = false;
        }

        private final Runnable translationClock = new Runnable() {
            @Override public void run() {
                if (job == null || !isCurrentTranslation() || job.task().isComplete()) return;
                long seconds = (android.os.SystemClock.elapsedRealtime() - job.created) / 1000;
                String count = job.total == 0 ? "" : " " + job.done + "/" + job.total;
                progress((job.fallback != null && job.fallback.lastMl ? activity.ui("ml.running") : activity.ui("task.translating") + " " + job.model.family()) + count + " \u00b7 " + seconds + " s");
                action.postDelayed(this, 1000);
            }
        };

        private void refreshPreview() {
            if (job == null || !isCurrentTranslation()) return;
            action.removeCallbacks(translationClock);
            translationClock.run();
            if (job.done > 0 && job.done < job.total && !job.preview.isEmpty()) {
                setPostText(content, job.preview + post.text.substring(job.offset),
                        java.util.Collections.emptyList());
            }
        }

        private void progress(String label) {
            showAction(label + "  ×", () -> {
                stop();
                suppressPrefetch = true;
                setSource(source);
            });
            busy = true;
            action.setContentDescription(label + ", " + activity.ui("common.cancel"));
        }

        private void installationChanged() {
            if (waiting == null) return;
            if (!isCurrentTranslation()) {
                stop();
                return;
            }
            if (waiting.active) {
                progress(activity.m2mStatus(activity.offlineModels(), model()));
                return;
            }
            OfflineModels models = activity.offlineModels();
            if (!models.readyForTranslation(model()) && model().id.equals(models.downloads.model())
                    && models.downloads.active() && waiting.error == null) {
                progress(activity.ui("models.waiting_network"));
                return;
            }
            String error = waiting.error;
            stop();
            if (activity.offlineModels().readyForTranslation(model())) beginTranslation();
            else {
                setSource(source);
                if (error != null) error(error);
            }
        }

        private void error(String message) {
            translationError.setText(message);
            translationError.setVisibility(View.VISIBLE);
        }

        private void beginTranslation() { begin(false); }

        private void begin(boolean force) {
            if (busy || !isCurrentTranslation()) return;
            translationError.setVisibility(View.GONE);
            if (alreadyInTargetLanguage()) return;
            suppressPrefetch = false;
            String saved = force ? null : cached();
            if (saved != null) {
                showTranslation(saved, true);
                return;
            }
            if (!ContextModelStore.supported() || !model().supports(source, target)) {
                error(activity.ui(!ContextModelStore.supported()
                        ? "models.requires_arm64" : "models.m2m_pair_unsupported"));
                showAction(activity.ui("telegram.change_source"), this::chooseSource);
                return;
            }
            M2mModelStore model = model();
            OfflineModels models = activity.offlineModels();
            if (!models.readyForTranslation(model) && !TranslationFallback.enabled(activity, source, target)) {
                chosen = model;
                OfflineModels.M2mInstall install = models.m2mInstall(model);
                Runnable follow = () -> {
                    if (!isCurrentTranslation() || model != model()) return;
                    waiting = install;
                    waiting.observers.add(installObserver);
                    if (install.active) installationChanged();
                    else progress(activity.ui(model.id.equals(models.downloads.model())
                            ? "models.waiting_network" : "models.import"));
                };
                if (install.active || (model.id.equals(models.downloads.model()) && models.downloads.active())) follow.run();
                else {
                    showAction(activity.ui("models.fetch_missing"), this::beginTranslation);
                    activity.showAddM2mModel(models, model, follow);
                }
                return;
            }
            if (waiting != null) stop();
            preloadPaused = false;
            requestedTranslations++;
            if (!force && prefetchingPost == this && prefetchingTranslation.model == model
                    && source.equals(prefetchingTranslation.source) && target.equals(prefetchingTranslation.target)) {
                job = prefetchingTranslation;
                prefetchingPost = null;
                prefetchingTranslation = null;
            } else {
                stopPrefetch();
                if (force) postTranslation.retryModel(model);
                job = postTranslation.translate(post.url, post.text, source, target, model);
            }
            job.update = this::refreshPreview;
            refreshPreview();
            TelegramPostTranslation.Job current = job;
            current.task().addOnCompleteListener(result -> {
                requestedTranslations--;
                if (current == job) action.removeCallbacks(translationClock);
                if (current == job && isCurrentTranslation()) {
                    job = null;
                    if (result.isSuccessful()) {
                        suppressPrefetch = true;
                        String name = current.usedBackup && current.usedPrimary
                                ? current.model.name + " + " + ModelPreferences.ML
                                : TelegramPostTranslation.resultModel(current.model.name, current.usedBackup);
                        showTranslation(result.getResult(), true, name);
                        if (current.usedBackup && !current.partial)
                            android.widget.Toast.makeText(activity, activity.ui("ml.done"), android.widget.Toast.LENGTH_SHORT).show();
                        if (current.partial) error(activity.ui("telegram.partial_translation"));
                    } else {
                        suppressPrefetch = true;
                        original();
                        if (current.missingPacks || (current.fallback != null && current.fallback.missing)) {
                            error(activity.ui("ml.missing"));
                            showAction(activity.ui("models.fetch_missing"), activity::showMlPacks);
                        } else if (TelegramTranslationText.memoryError(result.getException())) {
                            error(activity.ui("telegram.translation_memory"));
                            showAction(activity.ui("transcript.translation_model"), this::chooseModel);
                        } else if (model.loadError != null) {
                            error(activity.ui("models.m2m_open_failed"));
                            showAction(activity.ui("models.reinstall"), () -> activity.showTranslationModelSetup(model));
                        } else {
                            error(activity.ui("telegram.translation_failed"));
                            showAction(activity.ui("common.retry"), () -> begin(true));
                        }
                    }
                }
                translateNextNearbyPost();
            });
        }

        private boolean isCurrentTranslation() {
            return valid(request) && card.isAttachedToWindow();
        }

        private boolean canPrefetch() {
            return !preloadPaused && postTranslation.ready() && model() == postTranslation.current()
                    && isCurrentTranslation() && !busy && !suppressPrefetch && waiting == null && source != null
                    && !target.equals(source) && ContextModelStore.supported()
                    && model().supports(source, target) && cached() == null;
        }

        private void showTranslation(String translated, boolean show) {
            showTranslation(translated, show, model().name);
        }

        private void showTranslation(String translated, boolean show, String modelName) {
            if (readingPost == this) stopPostSpeech();
            showSpeechStatus("");
            displayed = translated;
            showingTranslation = show;
            if (!show) translationError.setVisibility(View.GONE);
            if (show) translatedPosts.add(post.url);
            else translatedPosts.remove(post.url);
            setPostText(content, show ? translated : post.text,
                    show ? java.util.Collections.emptyList() : post.links);
            if (show) {
                SpannableString original = linkifyPostText(post.text, post.links);
                URLSpan[] spans = original.getSpans(0, original.length(), URLSpan.class);
                java.util.Arrays.sort(spans, java.util.Comparator.comparingInt(original::getSpanStart));
                android.text.SpannableStringBuilder links = new android.text.SpannableStringBuilder();
                java.util.Set<String> urls = new java.util.HashSet<>();
                for (URLSpan span : spans) {
                    if (!urls.add(span.getURL())) continue;
                    links.append(links.length() == 0 ? activity.ui("telegram.original_links") + "\n" : "\n");
                    int start = links.length();
                    links.append(original.toString(), original.getSpanStart(span), original.getSpanEnd(span));
                    links.setSpan(new URLSpan(span.getURL()), start, links.length(),
                            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                displayPostLinks(originalLinks, links);
                originalLinks.setVisibility(links.length() == 0 ? View.GONE : View.VISIBLE);
            } else {
                originalLinks.setVisibility(View.GONE);
            }
            showAction(show ? activity.ui("telegram.view_original") + " · " + modelName : translateLabel(),
                    show ? () -> showTranslation(translated, false) : this::beginTranslation);
        }

        private void showAction(String label, Runnable click) {
            action.setContentDescription(null);
            busy = click == null;
            postTranslationAction(action, label, click);
        }
    }

    private void setPostText(TextView content, String text, List<TelegramPublicContent.TextLink> links) {
        displayPostLinks(content, linkifyPostText(text, links));
    }

    private SpannableString linkifyPostText(String text, List<TelegramPublicContent.TextLink> links) {
        SpannableString linked = new SpannableString(text);
        android.text.util.Linkify.addLinks(linked, android.text.util.Linkify.WEB_URLS);
        for (TelegramPublicContent.TextLink link : links) {
            for (URLSpan span : linked.getSpans(link.start, link.end, URLSpan.class)) {
                linked.removeSpan(span);
            }
            linked.setSpan(new URLSpan(link.url), link.start, link.end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return linked;
    }

    private void displayPostLinks(TextView content, android.text.Spannable linked) {
        Consumer<TelegramLink> navigate = openPostLink;
        for (URLSpan span : linked.getSpans(0, linked.length(), URLSpan.class)) {
            TelegramLink target;
            try {
                target = TelegramLink.parse(span.getURL());
            } catch (Exception otherLink) {
                continue;
            }
            int start = linked.getSpanStart(span);
            int end = linked.getSpanEnd(span);
            int flags = linked.getSpanFlags(span);
            linked.removeSpan(span);
            linked.setSpan(new URLSpan(span.getURL()) {
                @Override public void onClick(View widget) {
                    navigate.accept(target);
                }
            }, start, end, flags);
        }
        content.setText(linked);
        content.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
    }

    private Button postTextAction() {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setTextSize(settings.textSize(15));
        button.setTextColor(PlayerAppearance.color(activity, android.R.attr.textColorLink));
        button.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        button.setStateListAnimator(null);
        button.setMinimumHeight(dp(48));
        button.setMinimumWidth(dp(48));
        button.setPadding(0, 0, 0, 0);
        return button;
    }

    private static void postTranslationAction(Button button, String label, Runnable click) {
        button.setText(label);
        button.setVisibility(View.VISIBLE);
        button.setEnabled(click != null);
        button.setOnClickListener(click == null ? null : view -> click.run());
    }

    private static String formatDate(String date) {
        try {
            return java.time.OffsetDateTime.parse(date).atZoneSameInstant(java.time.ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
        } catch (java.time.DateTimeException invalid) {
            return date;
        }
    }

    private void showSaved(LinearLayout body, TelegramLink link) {
        File file = saved(link);
        if (file != null) action(body, activity.ui("telegram.play_saved"), () -> openInMainPlayer(link, false));
    }

    private File saved(TelegramLink link) { return store.findBySource(SavedVideoStore.telegramKey(link.source)); }

    private void startDownload(TelegramLink link) {
        remember(link.url.toString());
        dismiss();
        download.accept(link.source);
    }

    private void image(LinearLayout body, String address, int request) {
        image(body, address, 0, request, null);
    }

    private android.widget.FrameLayout image(LinearLayout body, String address, int fileId, int request,
                       Consumer<android.widget.FrameLayout> mediaAction) {
        boolean remote = allowedImage(address);
        if (!remote && fileId == 0 && mediaAction == null) return null;
        android.widget.FrameLayout preview = new android.widget.FrameLayout(activity);
        body.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        ImageView image = new ImageView(activity);
        image.setAdjustViewBounds(true);
        image.setMaxHeight(dp(260));
        image.setVisibility(View.GONE);
        android.widget.FrameLayout cover = new android.widget.FrameLayout(activity);
        preview.addView(cover, new android.widget.FrameLayout.LayoutParams(-1, -2));
        cover.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -2));
        if (mediaAction != null) {
            image.setOnClickListener(view -> mediaAction.accept(preview));
            android.widget.ImageButton button = new android.widget.ImageButton(activity);
            button.setImageResource(android.R.drawable.ic_media_play);
            button.setImageTintList(PlayerAppearance.mediaIconTint());
            button.setContentDescription(activity.ui("player.play_video"));
            android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
            background.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            background.setColor(0xB0000000);
            button.setBackground(background);
            button.setPadding(dp(12), dp(12), dp(12), dp(12));
            button.setOnClickListener(view -> mediaAction.accept(preview));
            cover.addView(button, new android.widget.FrameLayout.LayoutParams(dp(48), dp(48),
                    android.view.Gravity.CENTER));
        }
        if (remote || fileId != 0) {
            Runnable load = new Runnable() {
                @Override public void run() {
                    AtomicBoolean cancelled = new AtomicBoolean();
                    if (contentScroll != null) activePreviews.put(preview, () -> {
                        cancelled.set(true);
                        if (image.getDrawable() != null) {
                            // Preserve layout while the bitmap is evicted, including on reverse scroll.
                            image.setMinimumHeight(image.getHeight());
                            image.setImageDrawable(null);
                            if (mediaAction == null) image.setOnClickListener(null);
                        }
                        pendingPreviews.put(preview, this);
                    });
                    loadPreview(address, fileId, request, remote, image, mediaAction == null, cancelled);
                }
            };
            if (contentScroll == null) load.run();
            else pendingPreviews.put(preview, load);
        }
        return preview;
    }

    private void loadPreview(String address, int fileId, int request, boolean remote,
                             ImageView image, boolean expandable, AtomicBoolean cancelled) {
        if (remote) {
            jobs.add(network.submit(() -> {
                if (cancelled.get()) return;
                try {
                    byte[] bytes = org.jsoup.Jsoup.connect(address).followRedirects(false).timeout(8_000)
                            .maxBodySize(2 * 1024 * 1024).ignoreContentType(true).execute().bodyAsBytes();
                    if (!cancelled.get()) displayImage(image, decodePreview(bytes), request, expandable, cancelled);
                } catch (Exception ignored) {
                    // Keep the caption and any video action when the thumbnail is unavailable.
                }
            }));
        } else if (fileId != 0 && session.get() instanceof TdJsonTelegramSessionClient) {
            TdJsonTelegramSessionClient client = (TdJsonTelegramSessionClient) session.get();
            client.downloadPreview(fileId, file -> {
                if (!valid(request) || session.get() != client || !connected() || cancelled.get()) return;
                jobs.add(network.submit(() -> {
                    if (cancelled.get() || Thread.currentThread().isInterrupted() || file.length() > MAX_PREVIEW_BYTES) return;
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(file.getAbsolutePath(), options);
                    if (!cancelled.get() && preparePreviewDecode(options)) {
                        displayImage(image, BitmapFactory.decodeFile(file.getAbsolutePath(), options),
                                request, expandable, cancelled);
                    }
                }));
            });
        }
    }

    private static boolean allowedImage(String address) {
        try {
            URI uri = URI.create(address);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            return "https".equals(uri.getScheme()) && uri.getUserInfo() == null && uri.getPort() == -1
                    && (host.endsWith(".cdn-telegram.org") || host.endsWith(".telegram-cdn.org")
                    || host.endsWith(".telesco.pe") || host.equals("t.me"));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static final int MAX_PREVIEW_BYTES = 2 * 1024 * 1024;

    private static Bitmap decodePreview(byte[] bytes) {
        if (bytes.length > MAX_PREVIEW_BYTES) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        return preparePreviewDecode(options)
                ? BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options) : null;
    }

    private static boolean preparePreviewDecode(BitmapFactory.Options options) {
        if (options.outWidth <= 0 || options.outHeight <= 0) return false;
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1280) {
            options.inSampleSize *= 2;
        }
        return true;
    }

    private void displayImage(ImageView image, Bitmap bitmap, int request, boolean expandable, AtomicBoolean cancelled) {
        if (bitmap == null) return;
        activity.runOnUiThread(() -> {
            if (cancelled.get() || !valid(request) || !image.isAttachedToWindow()) {
                bitmap.recycle();
                return;
            }
            image.setMinimumHeight(0);
            image.setImageBitmap(bitmap);
            image.setVisibility(View.VISIBLE);
            if (expandable) {
                image.setContentDescription(activity.ui("telegram.full_image"));
                image.setOnClickListener(view -> showFullscreenImage(bitmap));
            }
        });
    }

    private void showFullscreenImage(Bitmap bitmap) {
        if (imageViewer != null) return;
        Dialog viewer = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        FrameLayout page = new FrameLayout(activity);
        page.setBackgroundColor(Color.BLACK);

        ImageView full = new ImageView(activity);
        full.setScaleType(ImageView.ScaleType.FIT_CENTER);
        full.setImageBitmap(bitmap);
        full.setContentDescription(activity.ui("telegram.image"));
        page.addView(full, new FrameLayout.LayoutParams(-1, -1));

        ImageButton close = new ImageButton(activity);
        close.setImageResource(R.drawable.ic_file_info_close);
        close.setImageTintList(PlayerAppearance.mediaIconTint());
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setPadding(0, 0, 0, 0);
        close.setContentDescription(activity.ui("telegram.close_image"));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0xB0000000);
        close.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), circle, null));
        close.setOnClickListener(view -> viewer.dismiss());
        int target = dp(PlayerAppearance.MIN_TOUCH_DP);
        FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(target, target,
                Gravity.TOP | Gravity.END);
        closeParams.topMargin = dp(8);
        closeParams.setMarginEnd(dp(8));
        page.addView(close, closeParams);

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(page, (view, insets) -> {
            androidx.core.graphics.Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });
        viewer.setContentView(page);
        viewer.setOnDismissListener(ignored -> {
            if (imageViewer == viewer) imageViewer = null;
        });
        Window window = viewer.getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
        imageViewer = viewer;
        viewer.show();
        window.setLayout(-1, -1);
        androidx.core.view.ViewCompat.requestApplyInsets(page);
    }

    void saveReadingPosition() {
        if (readingAccount == null || contentScroll == null || pendingPost != null) return;
        int top = contentScroll.getScrollY();
        int middle = top + contentScroll.getHeight() / 2;
        Map.Entry<String, View> anchor = null;
        for (Map.Entry<String, View> entry : postCards.entrySet()) {
            View card = entry.getValue();
            if (!card.isAttachedToWindow() || card.getHeight() == 0) continue;
            Rect bounds = postBounds(contentScroll, card);
            if (bounds.bottom <= top || bounds.top >= top + contentScroll.getHeight()) continue;
            if (readingPost != null && readingPost.card == card) {
                anchor = entry;
                break;
            }
            if (anchor == null || (bounds.top <= middle && bounds.bottom > middle)) anchor = entry;
        }
        if (anchor == null) return;
        String post = anchor.getKey();
        try {
            String channel = TelegramReadingHistory.channel(TelegramLink.parse(post));
            if (channel == null || ("guest".equals(readingAccount) && channel.startsWith("https://t.me/c/"))) return;
            int offset = Math.max(0, top - postBounds(contentScroll, anchor.getValue()).top);
            readingHistory.save(readingAccount, new TelegramReadingHistory.Position(channel, post, offset,
                    expandedPosts.contains(post), translatedPosts.contains(post),
                    post.equals(speechPost) ? speechKey : "", post.equals(speechPost) ? savedSentence : 0));
        } catch (Exception invalid) {
            // Only save posts with a usable Telegram permalink.
        }
    }

    private void resumeReading(TelegramReadingHistory.Position position, Runnable back) {
        open(position.post, back);
        resumedPosition = position;
        readingBack = back;
        pendingPost = position.post;
        pendingPostOffset = position.offset;
        if (position.expanded) expandedPosts.add(position.post);
        if (position.translated) translatedPosts.add(position.post);
        speechPost = position.post;
        speechKey = position.speechKey;
        savedSentence = position.sentence;
    }

    private void addResumeFallback(LinearLayout body, Runnable back) {
        TelegramReadingHistory.Position position = resumedPosition;
        if (position == null) return;
        action(body, activity.ui("telegram.reading_latest"), () -> open(position.channel,
                back != null ? back : readingBack != null ? readingBack : this::input));
    }

    private List<String> history() {
        List<String> items = new ArrayList<>();
        java.util.Set<String> addresses = new java.util.HashSet<>();
        try {
            JSONArray array = new JSONArray(history.getString("urls", "[]"));
            for (int i = 0; i < array.length(); i++) {
                String url = array.getString(i);
                if (addresses.add(historyAddressKey(url))) items.add(url);
            }
        } catch (org.json.JSONException ignored) {
            return items;
        }
        return items;
    }

    private void remember(String url) {
        List<String> items = history();
        String key = historyAddressKey(url);
        for (java.util.Iterator<String> iterator = items.iterator(); iterator.hasNext();) {
            String existing = iterator.next();
            if (!key.equals(historyAddressKey(existing))) continue;
            iterator.remove();
            if (!url.equals(existing)) {
                String state = history.getString("state:" + existing, null);
                history.edit().remove("state:" + existing).remove("opened:" + existing).putString("state:" + url, state).apply();
            }
            break;
        }
        history.edit().putLong("opened:" + url, System.currentTimeMillis()).apply();
        items.add(0, url);
        if (items.size() > HISTORY_LIMIT) {
            String evicted = items.remove(items.size() - 1);
            history.edit().remove("state:" + evicted).remove("opened:" + evicted).apply();
        }
        writeHistory(items);
    }

    private static String historyAddressKey(String url) {
        try {
            TelegramLink link = TelegramLink.parse(url);
            if (link.channel != null && !link.isBotProfile()) {
                String query = link.url.getRawQuery();
                return "https://t.me" + link.url.getRawPath().toLowerCase(java.util.Locale.ROOT)
                        + (query == null ? "" : "?" + query);
            }
        } catch (Exception ignored) {
            // Keep an obsolete address comparable by its stored value.
        }
        return url;
    }

    private void writeHistory(List<String> items) {
        history.edit().putString("urls", new JSONArray(items).toString()).apply();
    }

    void showHistory() {
        showHistory(this::dismiss, 0);
    }

    private void showHistory(Runnable back, int scrollPosition) {
        dismiss();
        List<String> items = history();
        LinearLayout list = column(0);
        LinearLayout continueReading = column(0);
        ScrollView scroll = new ScrollView(activity);
        String inputDraft = draft;
        Supplier<Runnable> historyBack = () -> {
            int position = scroll.getScrollY();
            return () -> {
                draft = inputDraft;
                showHistory(back, position);
            };
        };
        for (String url : items) {
            try {
                TelegramLink link = TelegramLink.parse(url);
                String status = !link.isComment() && saved(link) != null
                        ? activity.ui("telegram.saved") : history.getString("state:" + url, "");
                LinearLayout entry = column(0);
                HistoryLinkType type = HistoryLinkType.LINK;
                if (link.isPublicPost() || link.isPrivatePost()) type = HistoryLinkType.POST;
                else if (link.channel != null && !link.isBotProfile()) type = HistoryLinkType.CHANNEL;
                addHistoryLink(entry, url, type, () -> open(link, historyBack.get()), null, () -> {
                    items.remove(url);
                    writeHistory(items);
                    history.edit().remove("state:" + url).remove("opened:" + url).apply();
                    list.removeView(entry);
                    if (list.getChildCount() == 0) label(list, activity.ui("telegram.no_links"));
                });
                if (!status.isEmpty() && !"Tải lỗi".equals(status)) {
                    label(entry, "Chờ tải".equals(status) ? activity.ui("telegram.waiting_download") : status);
                }
                list.addView(entry, new LinearLayout.LayoutParams(-1, -2));
            } catch (Exception invalid) {
                // Ignore obsolete entries.
            }
        }
        if (list.getChildCount() == 0) label(list, activity.ui("telegram.no_links"));
        LinearLayout sections = column();
        sections.addView(continueReading);
        addHistoryHeading(sections, "telegram.history_opened");
        sections.addView(list);
        scroll.addView(sections);
        LinearLayout page = column(0);
        PlayerAppearance.addPageHeader(page, settings, activity.ui("telegram.history"), back);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        AlertDialog historyDialog = new PlayerAppearance.DialogBuilder(activity, settings).setView(page).create();
        historyDialog.setOnCancelListener(ignored -> back.run());
        dialog = historyDialog;
        historyDialog.show();
        Window window = historyDialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    PlayerAppearance.color(activity, android.R.attr.colorBackground)));
            window.setLayout(-1, -1);
        }
        if (scrollPosition > 0) scroll.post(() -> scroll.scrollTo(0, scrollPosition));
        boolean[] restoreAfterReadingLoads = {scrollPosition > 0};
        refreshReadingHistory = () -> resolveReadingAccount(account -> {
            if (dialog != historyDialog || !historyDialog.isShowing()) return;
            continueReading.removeAllViews();
            List<TelegramReadingHistory.Position> positions = readingHistory.list(account);
            if (!positions.isEmpty()) addHistoryHeading(continueReading, "telegram.reading_continue");
            for (TelegramReadingHistory.Position position : positions) {
                Runnable resume = () -> resolveReadingAccount(current -> {
                    if (account.equals(current) && dialog == historyDialog) resumeReading(position, historyBack.get());
                });
                addHistoryLink(continueReading, position.channel, HistoryLinkType.RESUME, resume,
                        () -> open(position.channel, historyBack.get()), () -> {
                            readingHistory.remove(account, position.channel);
                            refreshReadingHistory.run();
                        });
            }
            if (restoreAfterReadingLoads[0]) {
                restoreAfterReadingLoads[0] = false;
                scroll.post(() -> scroll.scrollTo(0, scrollPosition));
            }
        });
        refreshReadingHistory.run();
    }

    private enum HistoryLinkType {
        RESUME(R.drawable.ic_telegram_history_bookmark, "telegram.reading_continue"),
        CHANNEL(R.drawable.ic_telegram_history_channel, "telegram.history_channel"),
        POST(R.drawable.ic_telegram_history_post, "telegram.history_post"),
        LINK(R.drawable.ic_control_telegram, "telegram.history_link");

        final int icon;
        final String labelKey;

        HistoryLinkType(int icon, String labelKey) {
            this.icon = icon;
            this.labelKey = labelKey;
        }
    }

    private void addHistoryHeading(LinearLayout parent, String labelKey) {
        TextView heading = new TextView(activity);
        heading.setText(activity.ui(labelKey));
        heading.setTextSize(settings.textSize(16));
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setPadding(0, dp(8), 0, dp(4));
        androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
        parent.addView(heading, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addHistoryLink(LinearLayout parent, String url, HistoryLinkType type, Runnable openLink,
                                Runnable openLatest, Runnable remove) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int touchSize = dp(PlayerAppearance.MIN_TOUCH_DP);

        TextView address = new TextView(activity);
        address.setText(url);
        address.setTextSize(settings.textSize(15));
        address.setSingleLine(true);
        address.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        address.setMinHeight(touchSize);
        address.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.graphics.drawable.Drawable icon = AppCompatResources.getDrawable(activity, type.icon).mutate();
        icon.setTintList(PlayerAppearance.IconRole.NEUTRAL.tint(activity));
        icon.setBounds(0, 0, dp(20), dp(20));
        address.setCompoundDrawablesRelative(icon, null, null, null);
        address.setCompoundDrawablePadding(dp(PlayerAppearance.CONTROL_GAP_DP));
        address.setContentDescription(activity.ui(type.labelKey) + " · " + url);
        address.setOnClickListener(view -> openLink.run());
        row.addView(address, new LinearLayout.LayoutParams(0, -2, 1));

        android.widget.ImageButton options = new android.widget.ImageButton(activity);
        options.setImageResource(R.drawable.ic_control_more);
        options.setImageTintList(PlayerAppearance.IconRole.NEUTRAL.tint(activity));
        options.setScaleType(ImageView.ScaleType.CENTER);
        options.setContentDescription(activity.ui("common.options") + " · " + url);
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            options.setBackgroundResource(ripple.resourceId);
        }
        options.setOnClickListener(anchor -> {
            PlayerPopupMenu menu = new PlayerPopupMenu(anchor, settings);
            menu.add(activity.ui("telegram.reading_continue")).setOnMenuItemClickListener(item -> {
                openLink.run();
                return true;
            });
            if (openLatest != null) {
                menu.add(activity.ui("telegram.reading_latest")).setOnMenuItemClickListener(item -> {
                    openLatest.run();
                    return true;
                });
            }
            String removeLabel = activity.ui("home.remove_history");
            menu.add(1, PlayerAppearance.dangerLabel(activity, removeLabel)).setOnMenuItemClickListener(item -> {
                new PlayerAppearance.DialogBuilder(activity, settings)
                        .setTitle(removeLabel)
                        .setMessage(url)
                        .setNegativeButton(activity.ui("common.cancel"), null)
                        .setPositiveButton(removeLabel, (window, which) -> remove.run())
                        .show();
                return true;
            });
            menu.show();
        });
        row.addView(options, new LinearLayout.LayoutParams(touchSize, touchSize));
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    static void recordTransfer(Context context, VideoSourceResolver.Source source, String status) {
        try {
            String url = TelegramLink.parse(source.url.toExternalForm()).url.toString();
            SharedPreferences history = context.getSharedPreferences("telegram_link_history", Context.MODE_PRIVATE);
            JSONArray urls = new JSONArray(history.getString("urls", "[]"));
            String key = historyAddressKey(url);
            for (int i = 0; i < urls.length(); i++) {
                String stored = urls.optString(i);
                if (!key.equals(historyAddressKey(stored))) continue;
                history.edit().putString("state:" + stored, status).apply();
                break;
            }
        } catch (Exception ignored) {
            // The standalone URL downloader may have no Telegram history entry.
        }
    }

    private LinearLayout column() {
        return column(PlayerAppearance.HORIZONTAL_INSET_DP);
    }

    private LinearLayout column(int horizontalPadding) {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(horizontalPadding), dp(4), dp(horizontalPadding), dp(4));
        return layout;
    }

    private void label(LinearLayout parent, String text) {
        TextView label = new TextView(activity);
        label.setText(text);
        label.setTextSize(15);
        label.setTextIsSelectable(true);
        label.setPadding(0, dp(6), 0, dp(6));
        parent.addView(label, new LinearLayout.LayoutParams(-1, -2));
    }

    private void action(LinearLayout parent, String title, Runnable click) {
        action(parent, title, false, click);
    }

    private void action(LinearLayout parent, String title, boolean primary, Runnable click) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        if (parent.getChildCount() != 0) params.topMargin = dp(PlayerAppearance.CONTROL_GAP_DP);
        parent.addView(actionButton(title, primary, click), params);
    }

    private Button actionButton(String title, boolean primary, Runnable click) {
        Button button = new Button(activity);
        button.setAllCaps(false);
        button.setText(title);
        button.setMinimumHeight(dp(48));
        PlayerAppearance.styleButton(button, primary, settings);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private void addInlineMedia(LinearLayout parent, View media, java.util.function.Supplier<Float> aspect) {
        addInlineMedia(parent, media, aspect, 120);
    }

    private void addInlineMedia(LinearLayout parent, View media, java.util.function.Supplier<Float> aspect,
                                int minimumHeight) {
        android.widget.FrameLayout frame = new android.widget.FrameLayout(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (media.getVisibility() == View.GONE) {
                    setMeasuredDimension(View.MeasureSpec.getSize(widthSpec), 0);
                    return;
                }
                int width = View.MeasureSpec.getSize(widthSpec);
                float ratio = aspect.get();
                int maxHeight = Math.max(dp(minimumHeight), Math.round(
                        getResources().getConfiguration().screenHeightDp * 0.60f
                                * getResources().getDisplayMetrics().density));
                int height = Math.max(dp(minimumHeight), Math.min(maxHeight, Math.round(width / ratio)));
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            }
        };
        frame.addView(media, new android.widget.FrameLayout.LayoutParams(-1, -1));
        parent.addView(frame, new LinearLayout.LayoutParams(-1, -2));
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
    private boolean valid(int request) { return generation == request && dialog != null && dialog.isShowing(); }

    private void dismiss() { dismiss(false); }

    private void dismiss(boolean keepModel) {
        saveReadingPosition();
        postTranslation.observe(() -> {});
        OfflineModels models = activity.offlineModels();
        for (M2mModelStore model : models.translationModels()) models.m2mInstall(model).observers.remove(installStatus);
        if (asrLabel != null) asrLabel.removeCallbacks(checkAsrTransfer);
        asrLabel = null;
        asrDot = null;
        asrSpinner = null;
        if (!keepModel) {
            asr.release();
            asr.source = null;
            asr.configured = null;
            asrPaused = false;
        }
        modelLabel = null;
        modelDot = null;
        modelSpinner = null;
        if (!keepModel) {
            channelModel = null;
            preloadPaused = false;
        }
        stopPostSpeech();
        stopInlinePlayback();
        generation++;
        if (imageViewer != null) {
            imageViewer.dismiss();
            imageViewer = null;
        }
        if (postLanguageDialog != null) postLanguageDialog.dismiss();
        pendingPostLoad = null;
        pendingPublicSearch = null;
        activeSearch = null;
        returnSearch = null;
        pendingChannelLoad = null;
        if (contentScroll != null) contentScroll.removeCallbacks(selectNearbyTranslations);
        contentScroll = null;
        nearbyTranslations.clear();
        stopPrefetch();
        for (PostTranslationControls controls : translationControls.values()) controls.stop();
        postTranslation.reset(keepModel);
        translationControls.clear();
        scrollDirection = 1;
        contentHeading = null;
        currentAddress = null;
        readingAccount = null;
        resumedPosition = null;
        readingBack = null;
        refreshReadingHistory = null;
        speechPost = null;
        speechKey = "";
        savedSentence = 0;
        pendingScroll = -1;
        pendingPost = null;
        postCards.clear();
        pendingPreviews.clear();
        activePreviews.clear();
        detectingPostLanguages.clear();
        translatedPosts.clear();
        expandedPosts.clear();
        openPostLink = null;
        loadNearEnd = null;
        for (Future<?> job : jobs) job.cancel(true);
        jobs.clear();
        Dialog old = dialog;
        dialog = null;
        if (old != null) old.dismiss();
    }

    void close() {
        dismiss();
        if (postSpeech != null) postSpeech.close();
        postTranslation.close();
        asr.close();
        playbackPositions.clear();
        unavailableEmbeds.clear();
        network.shutdownNow();
    }
}
