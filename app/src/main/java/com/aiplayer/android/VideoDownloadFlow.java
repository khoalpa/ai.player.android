package com.aiplayer.android;

import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class VideoDownloadFlow {
    private static VideoDownloadFlow instance;

    static synchronized VideoDownloadFlow get(Context context) {
        if (instance == null) instance = new VideoDownloadFlow(context, new SavedVideoStore(context));
        return instance;
    }

    private final Context context;
    private final android.content.SharedPreferences backgroundState;
    private TdJsonTelegramSessionClient detachedTelegram;
    private MainActivity activity;
    private InterfaceLanguages languages;
    private AppSettings settings;
    private final SavedVideoStore store;
    private Supplier<TelegramSessionClient> telegram;
    private Runnable login;
    private Consumer<URL> openTelegram;
    private Consumer<File> openVideo;
    private Runnable onTransferChanged;
    private AlertDialog dialog;
    private MainActivity.TaskPage progressPage;
    private OpenSourceSheet inputSheet;
    private String address = "";
    private Transfer active;
    private VideoSourceResolver.Source awaitingLogin;
    private VideoSourceResolver.Source failedSource;
    private boolean failedViaAccount;
    private boolean allowPublicFallback;
    private String error;
    private File completed;
    private VideoSourceResolver.Source pageSource;
    private WebVideoFinder.SearchResult pageResults;
    private WebVideoSearchDialog webSearch;
    private String streamRetryAddress;
    private long streamRetryPosition;

    private VideoDownloadFlow(Context context, SavedVideoStore store) {
        this.context = context.getApplicationContext();
        this.store = store;
        languages = new InterfaceLanguages(this.context);
        backgroundState = this.context.getSharedPreferences("video_download_background", Context.MODE_PRIVATE);
        address = backgroundState.getString("source", "");
        if (!address.isEmpty()) {
            try {
                failedSource = VideoSourceResolver.classify(address);
                failedViaAccount = backgroundState.getBoolean("account", false);
                error = ui("player.download_retry");
            } catch (Exception invalid) {
                backgroundState.edit().clear().apply();
            }
        }
    }

    void attach(MainActivity activity, AppSettings settings, Supplier<TelegramSessionClient> telegram,
                Runnable login, Consumer<URL> openTelegram, Consumer<File> openVideo, Runnable onTransferChanged) {
        this.activity = activity;
        languages = activity.interfaceLanguages();
        this.settings = settings;
        this.telegram = telegram;
        this.login = login;
        this.openTelegram = openTelegram;
        this.openVideo = openVideo;
        this.onTransferChanged = onTransferChanged;
    }

    String ui(String key) { return languages.text(key); }

    boolean isDownloading() { return active != null; }

    boolean usesTelegramSession(TelegramSessionClient client) {
        return client != null && active != null && active.client == client;
    }

    String activeTitle() {
        if (active.title != null) return active.title;
        if (active.source.kind == VideoSourceResolver.Kind.TELEGRAM_PUBLIC_POST) {
            return "@" + active.source.channel + " · " + active.source.postId;
        }
        if (active.source.kind == VideoSourceResolver.Kind.TELEGRAM_PRIVATE_POST) return ui("player.telegram_video");
        String name = SavedVideoStore.nameFromUrl(active.source.url.toExternalForm());
        return TextUtils.isEmpty(name) ? active.source.url.getHost() : name;
    }

    String activeLabel() {
        if (active.searching) return ui("player.searching_page");
        if (active.checking) return ui("player.checking_link");
        return active.percent < 0 ? ui("player.downloading_video_wait")
                : ui("player.downloading_video_progress").replace("{percent}", Integer.toString(active.percent));
    }

    void show() {
        if (visible()) return;
        if (active != null) showProgress();
        else if (completed != null && completed.isFile()) showCompleted();
        else if (pageResults != null) showPageResults();
        else showInput();
    }

    void showTelegram(VideoSourceResolver.Source source) {
        if (active != null) {
            show();
            return;
        }
        address = source.url.toExternalForm();
        awaitingLogin = null;
        clearError();
        begin(source, connected());
    }

    private void showInput() {
        dismiss();
        completed = null;
        OpenSourceSheet sheet = new OpenSourceSheet(activity, settings, ui("player.download_url"), ui("common.close"));
        LinearLayout form = sheet.content();
        EditText field = new EditText(activity);
        field.setId(View.generateViewId());
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setImeOptions(EditorInfo.IME_ACTION_GO);
        field.setHint("https://");
        field.setTextSize(settings.textSize(16));
        field.setText(address);
        TextView fieldLabel = new TextView(activity);
        fieldLabel.setText(ui("player.https_link"));
        fieldLabel.setLabelFor(field.getId());
        WebVideoDialogLayout.add(form, fieldLabel, 8);

        LinearLayout entry = new LinearLayout(activity);
        entry.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout input = new LinearLayout(activity);
        input.setGravity(Gravity.CENTER_VERTICAL);
        int target = WebVideoDialogLayout.dp(activity, PlayerAppearance.MIN_TOUCH_DP);
        GradientDrawable outline = new GradientDrawable();
        outline.setColor(Color.TRANSPARENT);
        outline.setCornerRadius(WebVideoDialogLayout.dp(activity, 12));
        outline.setStroke(WebVideoDialogLayout.dp(activity, 1),
                PlayerAppearance.color(activity, android.R.attr.textColorSecondary));
        input.setBackground(outline);
        field.setBackground(null);
        field.setMinHeight(target);
        field.setPaddingRelative(WebVideoDialogLayout.dp(activity, 12), 0, 0, 0);
        input.addView(field, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton clear = new ImageButton(activity);
        clear.setImageResource(R.drawable.ic_file_info_close);
        clear.setImageTintList(PlayerAppearance.controlIconTint(activity));
        clear.setContentDescription(ui("player.clear_link"));
        android.util.TypedValue ripple = new android.util.TypedValue();
        activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        clear.setBackgroundResource(ripple.resourceId);
        clear.setOnClickListener(view -> field.setText(""));
        clear.setVisibility(address.isEmpty() ? View.GONE : View.VISIBLE);
        input.addView(clear, new LinearLayout.LayoutParams(target, target));
        entry.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        WebVideoDialogLayout.add(form, entry, 8);
        TextView sourceLabel = new TextView(activity);
        WebVideoDialogLayout.add(form, sourceLabel, 8);
        TextView problem = new TextView(activity);
        problem.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        WebVideoDialogLayout.add(form, problem, 8);
        LinearLayout actions = new LinearLayout(activity);
        actions.setOrientation(LinearLayout.VERTICAL);
        setInputMessage(problem, error == null ? "" : activity.displayFailure(error));
        boolean knownPage = isKnownPage();
        Button load = sheet.button(ui(knownPage ? "player.find_on_page" : "player.check_link"), true);
        load.setEnabled(!address.trim().isEmpty());
        load.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                address = s.toString();
                awaitingLogin = null;
                clearError();
                setInputMessage(problem, "");
                actions.setVisibility(View.GONE);
                clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                load.setEnabled(!s.toString().trim().isEmpty());
                load.setText(activity.ui(isKnownPage() ? "player.find_on_page" : "player.check_link"));
                updateSourceLabel(sourceLabel);
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        updateSourceLabel(sourceLabel);
        if (StorageSpace.isLowSpace(error)) {
            addAction(actions, ui("settings.storage"), () -> {
                dismiss();
                activity.openStorageFromDownload();
            });
        }
        if (knownPage) {
            sourceLabel.setText(activity.ui("player.page_link"));
            if (error == null) setInputMessage(problem, ui("player.find_on_page_help"));
            addAction(actions, activity.ui("player.open_page"), this::openWebSearch);
            addAction(actions, activity.ui("player.open_browser"), this::openOriginalPage);
        }
        if (failedSource != null && !allowPublicFallback) {
            addAction(actions, ui("common.retry"), () -> begin(failedSource, failedViaAccount && connected()));
        }
        if (failedSource != null && isTelegram(failedSource)) {
            if (failedViaAccount && allowPublicFallback) {
                addAction(actions, ui("player.try_public"), () -> {
                    VideoSourceResolver.Source source = failedSource;
                    if (source != null) begin(source, false);
                });
            } else if (!connected()) {
                addAction(actions, ui("telegram.sign_in_action"), () -> {
                    if (failedSource == null) return;
                    awaitingLogin = failedSource;
                    dismiss();
                    login.run();
                });
            }
            addAction(actions, ui("telegram.open_external"), () -> {
                if (failedSource != null) openTelegram.accept(failedSource.url);
            });
        }
        Button paste = sheet.button(ui("common.paste"), false);
        paste.setOnClickListener(view -> {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            android.content.ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                setInputMessage(problem, ui("player.clipboard_no_link"));
                return;
            }
            field.setText(clip.getItemAt(0).coerceToText(activity));
            field.setSelection(field.length());
        });
        var pasteParams = new LinearLayout.LayoutParams(-2, -2);
        pasteParams.setMarginStart(WebVideoDialogLayout.dp(activity, PlayerAppearance.CONTROL_GAP_DP));
        entry.addView(paste, pasteParams);
        form.addView(actions);
        sheet.setFooter(load);
        load.setOnClickListener(view -> {
            if (isKnownPage()) {
                findPageVideo();
                return;
            }
            try {
                VideoSourceResolver.Source source = VideoSourceResolver.classify(address);
                if (source.kind == VideoSourceResolver.Kind.UNSUPPORTED_PAGE) {
                    setInputMessage(problem, ui("player.use_telegram_post"));
                    return;
                }
                pageSource = null;
                if (isTelegram(source)) {
                    boolean account = connected() && (source.kind == VideoSourceResolver.Kind.TELEGRAM_PRIVATE_POST
                            || failedSource == null || failedViaAccount);
                    confirmTelegramDownload(source, account);
                } else {
                    checkDirectLink(source, load, field, paste, clear);
                }
            } catch (Exception invalid) {
                setInputMessage(problem, ui("player.invalid_video_link"));
            }
        });
        field.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            if (load.isEnabled()) load.performClick();
            return true;
        });
        inputSheet = sheet;
        sheet.show();
    }

    private static void setInputMessage(TextView view, String message) {
        view.setText(message);
        view.setVisibility(TextUtils.isEmpty(message) ? View.GONE : View.VISIBLE);
    }

    private void confirmTelegramDownload(VideoSourceResolver.Source source, boolean account) {
        if (source.kind == VideoSourceResolver.Kind.TELEGRAM_PRIVATE_POST && !account) {
            begin(source, false);
            return;
        }
        AlertDialog confirm = new PlayerAppearance.DialogBuilder(activity, settings)
                .setTitle(ui("player.download_video"))
                .setMessage(source.url.toExternalForm())
                .setNegativeButton(ui("common.back"), (dialog, which) -> showInput())
                .setPositiveButton(ui("player.download_video"), (dialog, which) -> begin(source, account))
                .create();
        confirm.setOnCancelListener(dialog -> showInput());
        display(confirm);
    }

    private void checkDirectLink(VideoSourceResolver.Source source, Button load, View... inputControls) {
        if (active != null) return;
        WebVideoFinder finder = new WebVideoFinder();
        Transfer transfer = new Transfer(source, false);
        transfer.checking = true;
        transfer.status = ui("player.connecting");
        transfer.cancelRequest = finder::cancel;
        active = transfer;
        load.setText(ui("player.checking_link"));
        load.setEnabled(false);
        for (View control : inputControls) control.setEnabled(false);
        notifyTransferChanged();
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            try {
                WebVideoFinder.Candidate candidate = finder.probe(source.url, false);
                if (candidate.kind == WebVideoFinder.Kind.PAGE) throw new WebVideoFinder.PageResponse();
                if (candidate.kind == WebVideoFinder.Kind.OTHER) {
                    throw new java.io.IOException(UiText.label("player.response_not_video"));
                }
                main.post(() -> {
                    if (active != transfer) return;
                    active = null;
                    boolean file = candidate.kind == WebVideoFinder.Kind.FILE || candidate.kind == WebVideoFinder.Kind.UNKNOWN;
                    WebVideoFinder.Candidate verified = file
                            ? new WebVideoFinder.Candidate(source.url, WebVideoFinder.Kind.FILE,
                                    candidate.kind == WebVideoFinder.Kind.UNKNOWN ? "" : candidate.format) : candidate;
                    pageResults = new WebVideoFinder.SearchResult(java.util.Collections.singletonList(verified), true);
                    notifyTransferChanged();
                    if (visible()) showPageResults();
                });
            } catch (WebVideoFinder.PageResponse page) {
                main.post(() -> {
                    if (active != transfer) return;
                    active = null;
                    pageSource = source;
                    address = source.url.toExternalForm();
                    clearError();
                    notifyTransferChanged();
                    if (visible()) showInput();
                });
            } catch (Exception failure) {
                main.post(() -> {
                    if (active == transfer) fail(transfer, errorMessage(failure), false);
                });
            }
        }, "video-link-check").start();
    }

    private boolean isKnownPage() {
        return pageSource != null && address.trim().equals(pageSource.url.toExternalForm());
    }

    private android.widget.Button addAction(LinearLayout form, String label, Runnable action) {
        var button = WebVideoDialogLayout.button(activity, settings, label, false, action);
        WebVideoDialogLayout.add(form, button, 8);
        return button;
    }

    private void updateSourceLabel(TextView label) {
        if (isKnownPage()) {
            label.setText(ui("player.page_link"));
            return;
        }
        try {
            VideoSourceResolver.Kind kind = VideoSourceResolver.classify(address).kind;
            if (kind == VideoSourceResolver.Kind.TELEGRAM_PRIVATE_POST) {
                label.setText(ui("player.private_post_login"));
                return;
            }
        } catch (Exception invalid) {
            // Keep the supported-source hint while the address is incomplete.
        }
        label.setText(ui("player.source_input_help"));
    }

    private static boolean isTelegram(VideoSourceResolver.Source source) {
        return source.kind == VideoSourceResolver.Kind.TELEGRAM_PUBLIC_POST
                || source.kind == VideoSourceResolver.Kind.TELEGRAM_PRIVATE_POST;
    }

    private boolean connected() {
        TelegramSessionClient client = telegram.get();
        return client != null && client.isNativeAvailable()
                && client.authorizationState() == TelegramAuthorizationFlow.State.READY;
    }

    void onTelegramReady() {
        if (awaitingLogin != null && active == null) begin(awaitingLogin, true);
    }

    private void begin(VideoSourceResolver.Source source, boolean account) {
        begin(source, account, null);
    }

    void saveTelegramForPlayback(VideoSourceResolver.Source source,
                                 java.util.function.BiConsumer<File, String> completion) {
        if (active != null || !connected()) {
            completion.accept(null, active != null ? ui("player.another_download")
                    : ui("player.telegram_verify_save"));
            return;
        }
        begin(source, true, completion);
    }

    private void begin(VideoSourceResolver.Source source, boolean account,
                       java.util.function.BiConsumer<File, String> completion) {
        begin(source, account, completion, false);
    }

    private void begin(VideoSourceResolver.Source source, boolean account,
                       java.util.function.BiConsumer<File, String> completion, boolean reload) {
        if (active != null) return;
        completed = null;
        awaitingLogin = null;
        clearError();
        dismiss();
        File existing = reload ? null : store.findBySource(SavedVideoStore.sourceKey(source));
        if (existing != null) {
            if (completion != null) {
                completion.accept(existing, null);
                return;
            }
            AlertDialog.Builder saved = new PlayerAppearance.DialogBuilder(activity, settings)
                    .setTitle(ui("player.already_saved"))
                    .setMessage(store.displayName(existing)).setNegativeButton(ui("common.close"), null)
                    .setPositiveButton(ui("player.open_saved"), (d, w) -> openVideo.accept(existing));
            if (source.kind == VideoSourceResolver.Kind.DIRECT_FILE) {
                saved.setNeutralButton(ui("common.reload"), (d, w) -> begin(source, false, null, true));
            }
            display(saved.create());
            return;
        }
        if (source.kind == VideoSourceResolver.Kind.TELEGRAM_PRIVATE_POST && !account) {
            failedSource = source;
            error = ui("player.telegram_private_login");
            showInput();
            return;
        }
        boolean telegramSource = isTelegram(source);
        if (telegramSource) TelegramContentScreen.recordTransfer(context, source, "Chờ tải");
        Transfer transfer = new Transfer(source, telegramSource && account);
        transfer.completion = completion;
        active = transfer;
        transfer.checking = !telegramSource;
        transfer.status = telegramSource
                ? (transfer.viaAccount ? ui("player.download_telegram_account") : ui("player.finding_public"))
                : ui("player.connecting");
        android.net.ConnectivityManager connectivity =
                context.getSystemService(android.net.ConnectivityManager.class);
        android.net.Network network = connectivity.getActiveNetwork();
        android.net.NetworkCapabilities capabilities = network == null ? null : connectivity.getNetworkCapabilities(network);
        if (capabilities == null || !capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            transfer.status = ui("models.waiting_network");
        }
        showProgress();
        notifyTransferChanged();
        transfer.client = transfer.viaAccount ? telegram.get() : null;
        transfer.token = java.util.UUID.randomUUID().toString();
        backgroundState.edit().putString("source", source.url.toExternalForm())
                .putBoolean("account", transfer.viaAccount).apply();
        if (!VideoDownloadBackground.schedule(context, transfer.token)) {
            fail(transfer, ui("player.download_retry"), false);
        } else {
            activity.requestWorkNotifications();
        }
    }

    android.app.Notification backgroundNotification(String token) {
        if (token == null || active == null || !token.equals(active.token)) return null;
        return VideoDownloadBackground.progress(context, this, token, active.status, active.percent);
    }

    void startBackground(String token, Runnable release) {
        if (active == null || !token.equals(active.token)) {
            release.run();
            return;
        }
        active.releaseBackground = release;
        Transfer transfer = active;
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            if (active != transfer) return;
            updateProgress(transfer, !isTelegram(transfer.source) ? ui("player.connecting")
                    : ui(transfer.viaAccount ? "player.download_telegram_account" : "player.finding_public"));
            runTransfer(transfer);
        });
    }

    boolean waitForNetwork(String token) {
        if (token == null || active == null || !token.equals(active.token)) return false;
        Transfer previous = active;
        // Replace the attempt so callbacks from the interrupted transfer cannot finish the new one.
        Transfer waiting = new Transfer(previous.source, previous.viaAccount);
        waiting.token = token;
        waiting.client = previous.client;
        waiting.completion = previous.completion;
        waiting.partial = previous.partial;
        waiting.percent = previous.percent;
        active = waiting;
        previous.releaseBackground = null;
        if (previous.httpDownload != null) {
            previous.httpDownload.pause();
            previous.cancelRequest = null;
        }
        stopTransfer(previous);
        updateProgress(waiting, ui("models.waiting_network"));
        return true;
    }

    void interruptBackground(String token) {
        if (token == null || active == null || !token.equals(active.token)) return;
        Transfer transfer = active;
        transfer.releaseBackground = null;
        stopTransfer(transfer);
        fail(transfer, ui("player.download_retry"), false);
    }

    void cancelBackground(String token) {
        if (token != null && active != null && token.equals(active.token)) {
            dismiss();
            cancel();
        }
    }

    private void runTransfer(Transfer transfer) {
        VideoSourceResolver.Source source = transfer.source;
        if (!isTelegram(source)) {
            download(transfer, source.url.toExternalForm());
        } else if (transfer.viaAccount) {
            if (transfer.client == null) {
                fail(transfer, ui("player.telegram_private_login"), false);
                return;
            }
            transfer.telegramResult = new TelegramSessionClient.MessageVideoResult() {
                @Override public void finished(String path, String failure) {
                    if (active != transfer) return;
                    if (failure != null) {
                        boolean fallback = source.kind == VideoSourceResolver.Kind.TELEGRAM_PUBLIC_POST
                                && !StorageSpace.isLowSpace(failure)
                                && !TelegramSessionClient.isSavePermissionError(failure);
                        fail(transfer, failure, fallback);
                        return;
                    }
                    transfer.title = new File(path).getName();
                    updateProgress(transfer, ui("player.saving_telegram"));
                    new TdlibSavedVideoImporter(context).importFile(path, () -> transfer.cancelled,
                            (file, problem) -> finish(transfer, file, problem, null));
                }

                @Override public boolean isCancelled() { return transfer.cancelled; }

                @Override public void progress(long bytes, long total) {
                    updateBytes(transfer, bytes, total);
                }
            };
            new TelegramVideoDownloadGate(transfer.client).download(source.url.toExternalForm(),
                    transfer.telegramResult);
        } else {
            transfer.cancelRequest = new TelegramPublicResolver().resolve(source, (media, failure) -> {
                if (active != transfer) return;
                if (failure != null) {
                    fail(transfer, errorMessage(failure), false);
                    return;
                }
                updateProgress(transfer, ui("player.downloading_public"));
                download(transfer, media);
            });
        }
    }

    private void download(Transfer transfer, String url) {
        transfer.httpDownload = store.download(url, !isTelegram(transfer.source), transfer.partial,
                (bytes, total) -> updateBytes(transfer, bytes, total),
                (file, failure) -> finish(transfer, file, failure, url));
        transfer.cancelRequest = transfer.httpDownload::cancel;
    }

    private void findPageVideo() {
        findPageVideo(null);
    }

    private void findPageVideo(java.util.List<String> observedUrls) {
        findPageVideo(observedUrls, true);
    }

    private void findPageVideo(java.util.List<String> observedUrls, boolean showDialog) {
        if (active != null || pageSource == null) return;
        WebVideoFinder finder = new WebVideoFinder();
        Transfer transfer = new Transfer(pageSource, false);
        transfer.searching = true;
        transfer.status = ui("player.checking_page_source");
        transfer.cancelRequest = finder::cancel;
        pageResults = null;
        active = transfer;
        if (showDialog && activity != null) showProgress();
        notifyTransferChanged();
        new Thread(() -> {
            WebVideoFinder.SearchResult results = null;
            String problem = null;
            try {
                results = observedUrls == null ? finder.find(transfer.source.url) : finder.verify(observedUrls);
            } catch (Exception failure) {
                problem = errorMessage(failure);
            }
            var found = results;
            var error = problem;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (active != transfer) return;
                if (error != null) {
                    fail(transfer, error, false);
                    return;
                }
                active = null;
                pageResults = found;
                notifyTransferChanged();
                if (visible()) showPageResults();
            });
        }, "web-video-finder").start();
    }

    private void openWebSearch() {
        if (pageSource == null || activity == null) return;
        dismiss();
        if (webSearch != null) webSearch.close();
        webSearch = new WebVideoSearchDialog(activity, settings, pageSource.url.toExternalForm(),
                this::findPageVideo, this::openOriginalPage);
    }

    void closeWebSearch() {
        if (webSearch != null) {
            webSearch.close();
            webSearch = null;
        }
    }

    private void showPageResults() {
        var sources = pageResults.sources;
        LinearLayout actions = WebVideoDialogLayout.body(activity);
        boolean directFile = pageSource == null && sources.size() == 1 && sources.get(0).kind == WebVideoFinder.Kind.FILE;
        String title = directFile ? "player.download_video" : pageSource == null ? "player.stream_title" : "player.page_video";
        WebVideoDialogLayout.header(actions, settings, ui(title), true, () -> {
            pageResults = null;
            showInput();
        });
        if (sources.isEmpty()) {
            TextView message = new TextView(activity);
            message.setText(ui(pageResults.hadCandidates ? "player.page_source_unavailable" : "player.page_source_missing"));
            WebVideoDialogLayout.add(actions, message, 8);
        }
        for (var source : sources) {
            String name = SavedVideoStore.nameFromUrl(source.url.toExternalForm());
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            LinearLayout labels = WebVideoDialogLayout.column(activity);
            TextView host = new TextView(activity);
            host.setText(source.format.isEmpty() ? source.url.getHost() : source.format + " · " + source.url.getHost());
            host.setSingleLine();
            host.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(host);
            if (!TextUtils.isEmpty(name)) {
                TextView filename = new TextView(activity);
                filename.setText(name);
                filename.setSingleLine();
                filename.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                labels.addView(filename);
            }
            var labelParams = new LinearLayout.LayoutParams(0, -2, 1);
            labelParams.setMarginEnd(WebVideoDialogLayout.dp(activity, 8));
            row.addView(labels, labelParams);
            var select = WebVideoDialogLayout.button(activity, settings,
                    ui("player.play_action"),
                    source == sources.get(0), () -> selectPageSource(source));
            row.addView(select, new LinearLayout.LayoutParams(-2, -2));
            if (source.kind == WebVideoFinder.Kind.FILE) {
                var download = WebVideoDialogLayout.button(activity, settings, ui("player.download_video"),
                        false, () -> downloadPageSource(source));
                row.addView(download, new LinearLayout.LayoutParams(-2, -2));
            }
            WebVideoDialogLayout.add(actions, row, 8);
        }
        if (pageSource != null) {
            var openPage = WebVideoDialogLayout.button(activity, settings, ui("player.open_page"),
                    sources.isEmpty(), this::openWebSearch);
            WebVideoDialogLayout.add(actions, openPage, 16);
            if (!sources.isEmpty()) addAction(actions, ui("player.search_again"), this::findPageVideo);
        }
        display(new PlayerAppearance.DialogBuilder(activity, settings)
                .setView(WebVideoDialogLayout.scroll(actions)).create());
    }

    private void selectPageSource(WebVideoFinder.Candidate candidate) {
        String sourceAddress = address.trim();
        long initialPosition = sourceAddress.equals(streamRetryAddress) ? streamRetryPosition : 0;
        streamRetryAddress = null;
        streamRetryPosition = 0;
        pageResults = null;
        dismiss();
        activity.playWebVideo(candidate, initialPosition, position -> {
            streamRetryAddress = sourceAddress;
            streamRetryPosition = position;
            if (pageSource == null) showInput();
            else findPageVideo();
        }, pageSource == null ? null : this::openWebSearch,
                candidate.kind == WebVideoFinder.Kind.FILE ? () -> downloadPageSource(candidate) : null);
    }

    private void downloadPageSource(WebVideoFinder.Candidate source) {
        pageResults = null;
        dismiss();
        begin(new VideoSourceResolver.Source(VideoSourceResolver.Kind.DIRECT_FILE,
                source.url, null, null), false);
    }

    private void openOriginalPage() {
        try {
            activity.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(pageSource.url.toExternalForm())));
        } catch (android.content.ActivityNotFoundException unavailable) {
            android.widget.Toast.makeText(context, ui("player.no_browser"),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void updateBytes(Transfer transfer, long bytes, long total) {
        if (active != transfer) return;
        if (transfer.checking) {
            transfer.checking = false;
        }
        transfer.percent = total > 0 ? (int) Math.min(100, 100.0 * bytes / total) : -1;
        String size = android.text.format.Formatter.formatShortFileSize(context, bytes);
        String progress = (transfer.percent >= 0 ? transfer.percent + "% · " : "") + size;
        updateProgress(transfer, ui("models.download_progress").replace("{progress}", progress));
    }

    private void showProgress() {
        dismiss();
        Transfer transfer = active;
        progressPage = activity.new TaskPage(activeLabel(), activeTitle());
        progressPage.action(ui("player.close_progress"), progressPage::dismiss);
        progressPage.stop(ui(transfer.searching ? "player.cancel_search" : "player.cancel_download"), () -> {
            if (active == transfer) {
                dismiss();
                cancel();
            }
        });
        progressPage.update(progressMessage(transfer.status), transfer.percent, null);
        progressPage.show();
    }

    private String progressMessage(String status) {
        return status + "\n\n" + ui("player.download_background");
    }

    private void updateProgress(Transfer transfer, String status) {
        if (active != transfer) return;
        transfer.status = status;
        if (transfer.releaseBackground != null) {
            VideoDownloadBackground.update(context, backgroundNotification(transfer.token));
        }
        if (progressPage != null && progressPage.isShowing()) {
            progressPage.title.setText(activeLabel());
            progressPage.info.setText(activeTitle());
            progressPage.update(progressMessage(status), transfer.percent, null);
        }
        notifyTransferChanged();
    }

    private void finish(Transfer transfer, File file, Exception failure, String mediaUrl) {
        if (active != transfer) {
            if (file != null && transfer.cancelled) file.delete();
            return;
        }
        if (failure != null) {
            if (failure instanceof WebVideoFinder.StreamResponse) {
                active = null;
                endBackground(transfer, true);
                var stream = ((WebVideoFinder.StreamResponse) failure).source;
                pageResults = new WebVideoFinder.SearchResult(java.util.Collections.singletonList(stream), true);
                notifyTransferChanged();
                if (visible()) showPageResults();
                return;
            }
            if (transfer.source.kind == VideoSourceResolver.Kind.DIRECT_FILE
                    && failure instanceof WebVideoFinder.PageResponse
                    && (pageSource == null || !address.trim().equals(pageSource.url.toExternalForm()))) {
                pageSource = transfer.source;
                address = pageSource.url.toExternalForm();
                active = null;
                endBackground(transfer, true);
                findPageVideo(null, visible());
                return;
            }
            fail(transfer, errorMessage(failure), false);
            return;
        }
        active = null;
        String key = SavedVideoStore.sourceKey(transfer.source);
        boolean telegramSource = isTelegram(transfer.source);
        String title = telegramSource ? transfer.title : SavedVideoStore.nameFromUrl(mediaUrl);
        if (telegramSource && title == null) title = "@" + transfer.source.channel + " · " + transfer.source.postId;
        store.remember(file, telegramSource ? "Telegram" : "URL", key, title);
        if (telegramSource) TelegramContentScreen.recordTransfer(context, transfer.source, null);
        completed = file;
        endBackground(transfer, true);
        if (transfer.token != null) VideoDownloadBackground.result(context, this, file, store.displayName(file));
        notifyTransferChanged();
        if (canHandOff(transfer)) {
            dismiss();
            transfer.completion.accept(file, null);
            return;
        }
        if (visible()) showCompleted();
        else android.widget.Toast.makeText(context, ui("player.video_saved"), android.widget.Toast.LENGTH_SHORT).show();
    }

    private String errorMessage(Exception error) {
        if (error instanceof UnknownHostException) return ui("player.host_unreachable");
        if (error instanceof SocketTimeoutException) return ui("player.connection_timeout");
        if (error instanceof java.net.ConnectException) return ui("player.video_server_unreachable");
        String message = error.getMessage();
        return TextUtils.isEmpty(message) ? ui("player.download_retry") : message;
    }

    private void fail(Transfer transfer, String message, boolean fallback) {
        active = null;
        if (isTelegram(transfer.source)) TelegramContentScreen.recordTransfer(context, transfer.source, "Tải lỗi");
        endBackground(transfer, false);
        if (transfer.token != null) VideoDownloadBackground.result(context, this, null, message);
        failedSource = transfer.source;
        failedViaAccount = transfer.viaAccount;
        allowPublicFallback = fallback;
        error = message;
        notifyTransferChanged();
        if (canHandOff(transfer)) {
            dismiss();
            transfer.completion.accept(null, message);
            return;
        }
        if (visible()) {
            dismiss();
            showInput();
        }
    }

    private boolean canHandOff(Transfer transfer) {
        return transfer.completion != null && activity != null
                && activity.getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED);
    }

    private void clearError() {
        failedSource = null;
        failedViaAccount = false;
        allowPublicFallback = false;
        error = null;
    }

    private void showCompleted() {
        File file = completed;
        display(new PlayerAppearance.DialogBuilder(activity, settings).setTitle(ui("player.video_saved"))
                .setMessage(store.displayName(file))
                .setNegativeButton(ui("player.try_another_link"), (d, w) -> {
                    completed = null;
                    dismiss();
                    showInput();
                })
                .setPositiveButton(ui("home.open"), (d, w) -> {
                    completed = null;
                    openVideo.accept(file);
                }).create());
    }

    private boolean visible() {
        return (progressPage != null && progressPage.isShowing()) || (dialog != null && dialog.isShowing()) || (inputSheet != null && inputSheet.isShowing());
    }

    private void display(AlertDialog next) {
        dismiss();
        dialog = next;
        PlayerAppearance.showDialog(dialog, settings);
    }

    private void dismiss() {
        if (progressPage != null) progressPage.dismiss();
        progressPage = null;
        if (inputSheet != null) inputSheet.dismiss();
        inputSheet = null;
        if (dialog != null) dialog.dismiss();
        dialog = null;
    }

    int activePercent() { return active == null ? -1 : active.percent; }

    void cancel() {
        Transfer transfer = active;
        active = null;
        if (transfer == null) return;
        if (isTelegram(transfer.source)) TelegramContentScreen.recordTransfer(context, transfer.source, "Chờ tải");
        stopTransfer(transfer);
        if (transfer.token != null && transfer.releaseBackground == null) {
            VideoDownloadBackground.cancelPending(context, transfer.token);
        }
        endBackground(transfer, true);
        notifyTransferChanged();
    }

    private void stopTransfer(Transfer transfer) {
        transfer.cancelled = true;
        if (transfer.cancelRequest != null) transfer.cancelRequest.run();
        if (transfer.client != null && transfer.telegramResult != null) {
            transfer.client.cancelMessageVideo(transfer.telegramResult);
        }
    }

    private void endBackground(Transfer transfer, boolean clearState) {
        store.discard(transfer.partial);
        if (transfer.token != null && clearState) backgroundState.edit().clear().apply();
        if (transfer.releaseBackground != null) transfer.releaseBackground.run();
        if (detachedTelegram != null && detachedTelegram == transfer.client) {
            detachedTelegram.closeTransport();
            detachedTelegram = null;
        }
    }

    private void notifyTransferChanged() {
        if (onTransferChanged != null) onTransferChanged.run();
    }

    boolean detach(TelegramSessionClient client) {
        boolean retain = active != null && active.token != null && usesTelegramSession(client)
                && client instanceof TdJsonTelegramSessionClient;
        if (retain) {
            detachedTelegram = (TdJsonTelegramSessionClient) client;
            detachedTelegram.detachListener();
        }
        if (active != null) {
            active.completion = null;
            if (active.token == null) cancel();
        }
        closeWebSearch();
        dismiss();
        activity = null;
        settings = null;
        telegram = null;
        login = null;
        openTelegram = null;
        openVideo = null;
        onTransferChanged = null;
        return retain;
    }

    TdJsonTelegramSessionClient takeDetachedTelegram() {
        TdJsonTelegramSessionClient client = detachedTelegram;
        detachedTelegram = null;
        return client;
    }

    private static final class Transfer {
        final VideoSourceResolver.Source source;
        final boolean viaAccount;
        String status;
        String title;
        String token;
        SavedVideoStore.PartialDownload partial = new SavedVideoStore.PartialDownload();
        SavedVideoStore.Download httpDownload;
        Runnable releaseBackground;
        int percent = -1;
        volatile boolean cancelled;
        Runnable cancelRequest;
        boolean searching;
        boolean checking;
        TelegramSessionClient client;
        TelegramSessionClient.MessageVideoResult telegramResult;
        java.util.function.BiConsumer<File, String> completion;

        Transfer(VideoSourceResolver.Source source, boolean viaAccount) {
            this.source = source;
            this.viaAccount = viaAccount;
        }
    }
}
