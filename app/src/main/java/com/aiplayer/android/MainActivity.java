package com.aiplayer.android;

import com.aiplayer.android.PlayerHomeView.TaskState;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.IntentCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.aiplayer.android.ModelPreferences.Task;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import java.io.File;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Editable;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.ListView;
import android.widget.ProgressBar;


import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.widget.TextViewCompat;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.Tracks;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerControlView;
import androidx.media3.ui.PlayerView;

@OptIn(markerClass = UnstableApi.class)
public final class MainActivity extends ComponentActivity {
    private enum DocumentRequest {
        OPEN_VIDEO, OPEN_SUBTITLES, EXPORT_TRANSCRIPT, EXPORT_MODEL, IMPORT_M2M_MODEL, IMPORT_VOSK_MODEL, IMPORT_WHISPER,
        IMPORT_M2M_LARGE_MODEL, IMPORT_TRANSLATE_GEMMA, IMPORT_HY_MT, IMPORT_GEMMA_IT, IMPORT_QWEN_LIGHT, IMPORT_QWEN, IMPORT_MANUAL_TRANSLATION,
        IMPORT_INTERFACE_LANGUAGE, EXPORT_INTERFACE_LANGUAGE, EXPORT_ONLINE_VIDEO
    }

    private final ActivityResultLauncher<Intent> videoPicker = documentLauncher(DocumentRequest.OPEN_VIDEO);
    private final ActivityResultLauncher<Intent> folderBrowser = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {});
    private final ActivityResultLauncher<Intent> subtitlePicker = documentLauncher(DocumentRequest.OPEN_SUBTITLES);
    private final ActivityResultLauncher<Intent> transcriptExporter = documentLauncher(DocumentRequest.EXPORT_TRANSCRIPT);
    private final ActivityResultLauncher<Intent> onlineVideoExporter = documentLauncher(DocumentRequest.EXPORT_ONLINE_VIDEO);
    private OnlineVideoExport onlineVideoExport;
    private final ActivityResultLauncher<Intent> modelExporter = documentLauncher(DocumentRequest.EXPORT_MODEL);
    private final ActivityResultLauncher<Intent> m2mPicker = documentLauncher(DocumentRequest.IMPORT_M2M_MODEL);
    private final ActivityResultLauncher<Intent> whisperPicker = documentLauncher(DocumentRequest.IMPORT_WHISPER);
    private final ActivityResultLauncher<Intent> voskPicker = documentLauncher(DocumentRequest.IMPORT_VOSK_MODEL);
    private final ActivityResultLauncher<Intent> m2mLargePicker = documentLauncher(DocumentRequest.IMPORT_M2M_LARGE_MODEL);
    private final ActivityResultLauncher<Intent> gemmaPicker = documentLauncher(DocumentRequest.IMPORT_TRANSLATE_GEMMA);
    private final ActivityResultLauncher<Intent> hyPicker = documentLauncher(DocumentRequest.IMPORT_HY_MT);
    private final ActivityResultLauncher<Intent> gemmaItPicker = documentLauncher(DocumentRequest.IMPORT_GEMMA_IT);
    private final ActivityResultLauncher<Intent> qwenLightPicker = documentLauncher(DocumentRequest.IMPORT_QWEN_LIGHT);
    private final ActivityResultLauncher<Intent> qwenPicker = documentLauncher(DocumentRequest.IMPORT_QWEN);
    private final ActivityResultLauncher<Intent> manualTranslationPicker =
            documentLauncher(DocumentRequest.IMPORT_MANUAL_TRANSLATION);
    private String pendingTranscriptExport;
    private String pendingVoskImport;
    private String pendingWhisperImport;
    private String pendingModelExport;
    private final ActivityResultLauncher<Intent> interfaceLanguageImporter =
            documentLauncher(DocumentRequest.IMPORT_INTERFACE_LANGUAGE);
    private final ActivityResultLauncher<Intent> interfaceLanguageExporter =
            documentLauncher(DocumentRequest.EXPORT_INTERFACE_LANGUAGE);
    private String pendingInterfaceLanguageExport;
    private InterfaceLanguages interfaceLanguages;
    private final Handler main = new Handler(Looper.getMainLooper());
    private static final long STATUS_TIMEOUT_MS = 4_000L;
    private static final long CONTROLS_TIMEOUT_MS = 3_000L;
    private static final long DECODER_RETRY_DELAY_MS = 500L;
    private static final String DECODER_RECLAIMED_KEY = "player.decoder_reclaimed";
    private final Runnable hideStatus = () -> showStatus("");
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            sync();
            appUpdates.maybeNotify();
            main.postDelayed(this, 80);
        }
    };

    private AppSettings settings;
    private AppUpdates appUpdates;
    private VideoSession session;
    private VideoWork work;
    private PlaybackSessionStore sessionStore;
    private SavedVideoStore videoStore;
    private VideoDownloadFlow videoDownloads;
    private TelegramContentScreen telegramContent;

    private TelegramContentScreen telegramContent() {
        if (telegramContent == null) {
            telegramContent = new TelegramContentScreen(this, settings, videoStore,
                    () -> telegramSession, this::showTelegramAccount, videoDownloads::showTelegram);
        }
        return telegramContent;
    }
    private TelegramSessionClient telegramSession;
    private TelegramAuthorizationFlow.State lastTelegramState;
    private Uri currentVideo;
    private String currentVideoIdentity;
    private String currentDurationRevision;
    private long savedTranscriptVersion = -1;
    private boolean destroyed;
    private boolean started;
    private AlertDialog transcriptReviewDialog;
    private final java.util.function.Consumer<String> workObserver = message -> {
        if (started && !destroyed) {
            stopImprovementForVideoTask();
            updateControls(message);
            showTranscriptReview();
        }
        refreshModelsAfterWork();
        onStorageWorkChanged();
    };

    private void showTranscriptReview() {
        VideoSession.TranscriptReview review = session.transcriptReview;
        if (!started || !hasVideo || !java.util.Objects.equals(currentVideo, session.videoUri())
                || review == null || transcriptReviewDialog != null) return;
        String[] rows = new String[review.conflicts.size()];
        boolean[] keep = new boolean[rows.length];
        for (int i = 0; i < rows.length; i++) {
            TranscriptCue old = review.conflicts.get(i);
            keep[i] = review.sameLanguage;
            StringBuilder replacement = new StringBuilder();
            for (TranscriptCue fresh : review.generated) {
                if (fresh.startMs >= old.endMs) break;
                if (!VideoSession.overlaps(old, fresh)) continue;
                if (replacement.length() > 0) replacement.append(' ');
                replacement.append(fresh.sourceText);
            }
            rows[i] = ui("review.sentence", "number", Integer.toString(i + 1))
                    + " · " + TranscriptParser.formatTime(old.startMs)
                    + "\n" + ui("transcript.review_edited", "text", old.sourceText)
                    + (old.hasTranslation() ? "\n" + ui("transcript.review_previous_translation", "text", old.targetText) : "")
                    + "\n" + ui("transcript.review_new_recognition", "text", replacement.length() == 0
                            ? ui("transcript.review_no_overlap") : replacement.toString());
        }
        AlertDialog.Builder builder = new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(review.sameLanguage ? ui("transcript.review_kept") : ui("transcript.review_changed_language"))
                .setNegativeButton(ui("transcript.keep_current"), (dialog, which) -> session.resolveTranscriptReview(review, null))
                .setPositiveButton(ui("transcript.apply_new"), (dialog, which) -> {
                    List<TranscriptCue> retained = new ArrayList<>();
                    for (int i = 0; i < keep.length; i++) {
                        if (keep[i]) retained.add(review.conflicts.get(i));
                    }
                    session.resolveTranscriptReview(review, retained);
                })
                .setOnCancelListener(dialog -> session.resolveTranscriptReview(review, null));
        if (review.sameLanguage) {
            builder.setMultiChoiceItems(rows, keep, (dialog, index, checked) -> keep[index] = checked);
        } else {
            builder.setItems(rows, (dialog, index) -> {});
        }
        AlertDialog dialog = builder.create();
        transcriptReviewDialog = dialog;
        dialog.setOnDismissListener(ignored -> transcriptReviewDialog = null);
        PlayerAppearance.showDialog(dialog, settings);
        if (!review.sameLanguage) {
            dialog.getListView().setOnItemClickListener(null);
        }
    }
    private boolean storageWorkBusy;
    private void onStorageWorkChanged() {
        if (storageWorkBusy && !session.busy && storagePage != null && settingsScreen == storagePage) {
            refreshVisibleStorage();
        }
        storageWorkBusy = session.busy;
    }

    private final TranslationOptionsDialog translationOptionsDialog = new TranslationOptionsDialog(this);
    private final Runnable modelObserver = () -> {
        if (hasWindowFocus() && work.models.downloads.active()) requestWorkNotifications();
        renderModels();
        translationOptionsDialog.refreshModelStatus();
        showWhisperImportResult();
        if (!work.models.pending()) refreshVisibleStorage();
    };
    private int openRequest;
    private int recognitionRetryRequest = -1;
    private CueSpeech speech;
    private BufferedCueSpeech bufferedSpeech;
    private ExoPlayer player;
    private Player playbackController;
    private boolean waitingForCaptionBuffer;
    private long captionPrebufferProgress;
    private long captionPrebufferProgressAt;
    private boolean wholeVideoBufferCancelled;
    private boolean seekingPlayback;
    private AlertDialog sentenceSplitDialog;
    private AlertDialog webVideoPlayer;
    private StreamingCaptions webVideoCaptions;
    private boolean decoderRetryUsed;
    private Runnable decoderRetry;
    private PlayerView playerView;
    private LinearLayout playbackArea;
    private FrameLayout surface;
    private boolean touchingControls;
    private final Runnable hideControls = this::hidePlaybackControls;
    private TextView subtitle;
    private TextView status;
    private LinearLayout feedback, playbackFooter;
    private Button statusDetails;
    private Button dismissStatus;
    private Button manageStorageStatus;
    private TextView title;
    private Button playerBack, optionsMenu;
    private PlayerHomeView home;
    private android.graphics.drawable.Drawable homeLogo;
    private boolean restoringTelegram;
    private SavedVideosDialog savedVideosDialog;
    private LinearLayout chrome, actions, shortcuts, transcriptPanel;
    private PlaybackLanguageLabel playbackLanguages;
    private View empty;
    private ProgressBar progress;
    private TextView progressLabel;
    private TextView missingTranslationNotice, transcriptTranslationStatus;
    private TextView captionBufferNotice;
    private String captionBufferNoticeMilestone;
    private View captionBufferNoticeRow;
    private Button captionBufferAction;
    private Button playWithoutCaptionBuffer, cancelCaptionBufferWait;
    private String captionBufferIssue;
    private boolean captionBufferTranslationIssue;
    private boolean captionBufferVoiceIssue;
    private View centerPlaybackControls, playbackControlsScrim, playbackBottomScrim;
    private int selectedTranscriptRow = -1;
    private Button jumpToTranslation;
    private TranscriptCue highlightedTranslationCue;
    private final Runnable clearTranslationHighlight = this::clearTranslationHighlight;
    private long skippedTranslationVersion = -1;
    private Button repairMissingTranslation, skipMissingTranslation;
    private Button primary, transcript, subtitlesButton, speechButton, followButton;
    private ImageButton cancel;
    private Button transcriptMissing;
    private Button improveSource;
    private Button improveTranslation;
    private Button manualTranslation;
    private ListView cueList;
    private CueAdapter cueAdapter;
    private boolean follow = true, fullscreen;
    private int activeRow = -1;
    private CueTimeline.Mode display = CueTimeline.Mode.SOURCE;
    private CueTimeline.Mode read = CueTimeline.Mode.OFF;
    private boolean skippedSubtitleMode;
    private boolean skippedSpeechMode;
    private boolean hasVideo;
    private FrameLayout screenHost;
    private View settingsScreen;
    private Runnable settingsParent;
    private final java.util.concurrent.ExecutorService storageIo =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private LinearLayout modelForm;
    private ModelTab modelTab;

    private boolean modelSessionBusy;
    private boolean settingsDetail;
    private java.util.function.BooleanSupplier languageSettingsChanged;
    private java.util.function.BooleanSupplier audioSettingsChanged;
    private CueSpeech audioPreview;
    private AppSettings appearanceDraft;
    private LinearLayout appearancePreview;
    private TextView telegramSettingsStatus;
    private TextView telegramSettingsDescription;
    private ProgressBar telegramSettingsProgress;
    private Button telegramSettingsAction;
    private Button telegramSettingsLogout;
    private LinearLayout telegramSettingsProfile;
    private TextView telegramSettingsAvatar;
    private TelegramSessionClient telegramProfileClient;
    private boolean telegramRequestPending;
    private boolean telegramLogoutPending;
    private String telegramConnectionError;
    private boolean lightTheme;
    private int orientation;

    @Override
    protected void onCreate(Bundle state) {
        settings = AppSettings.load(this);
        interfaceLanguages = new InterfaceLanguages(this);
        selectTheme();
        super.onCreate(state);
        appUpdates = new AppUpdates(this, () -> !hasVideo && settingsScreen == null
                && hasWindowFocus() && canInstallAppUpdate());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (handlePlayerBack()) return;
                setEnabled(false);
                try {
                    getOnBackPressedDispatcher().onBackPressed();
                } finally {
                    setEnabled(true);
                }
            }
        });
        if (state != null) pendingTranscriptExport = state.getString("pendingTranscriptExport");
        if (state != null) pendingVoskImport = state.getString("pendingVoskImport");
        if (state != null) pendingWhisperImport = state.getString("pendingWhisperImport");
        if (state != null) pendingModelExport = state.getString("pendingModelExport");
        if (state != null) pendingInterfaceLanguageExport = state.getString("pendingInterfaceLanguageExport");
        orientation = getResources().getConfiguration().orientation;
        sessionStore = new PlaybackSessionStore(this);
        work = VideoWork.obtain(this);
        session = work.session;
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this)
                .setEnableDecoderFallback(true);
        player = new ExoPlayer.Builder(this, renderers).build();
        playbackController = new androidx.media3.common.ForwardingPlayer(player) {
            @Override public void play() { requestPlayback(); }
            @Override public void pause() { pausePlayback(); }
            @Override public void setPlayWhenReady(boolean ready) {
                if (ready) requestPlayback();
                else pausePlayback();
            }
            @Override public void seekTo(long positionMs) {
                seekForPlayback(() -> player.seekTo(positionMs));
            }
            @Override public void seekTo(int mediaItemIndex, long positionMs) {
                seekForPlayback(() -> player.seekTo(mediaItemIndex, positionMs));
            }
            @Override public void seekBack() { seekForPlayback(player::seekBack); }
            @Override public void seekForward() { seekForPlayback(player::seekForward); }
            @Override public void seekToPrevious() { seekForPlayback(player::seekToPrevious); }
            @Override public void seekToNext() { seekForPlayback(player::seekToNext); }
            @Override public void seekToPreviousMediaItem() { seekForPlayback(player::seekToPreviousMediaItem); }
            @Override public void seekToNextMediaItem() { seekForPlayback(player::seekToNextMediaItem); }
            @Override public void seekToDefaultPosition() { seekForPlayback(player::seekToDefaultPosition); }
            @Override public void seekToDefaultPosition(int mediaItemIndex) {
                seekForPlayback(() -> player.seekToDefaultPosition(mediaItemIndex));
            }
        };
        videoStore = new SavedVideoStore(this);
        videoDownloads = VideoDownloadFlow.get(this);
        videoDownloads.attach(this, settings, () -> telegramSession,
                this::showTelegramAccount, this::openTelegramPost, this::openSavedVideo, this::onVideoDownloadChanged);
        savedVideosDialog = new SavedVideosDialog(this, videoStore, sessionStore, settings);
        installPlayerScreen();
        playerView.setPlayer(playbackController);
        applySystemBars();
        speech = new CueSpeech(this, this::showStatus, this::applyVideoVolume);
        bufferedSpeech = new BufferedCueSpeech(this, this::applyVideoVolume,
                this::canStartBufferedSpeech, () -> player.getCurrentPosition());
        work.attach(workObserver);
        work.attachModels(modelObserver);
        applyVideoVolume();
        player.addListener(new Player.Listener() {
            @Override
            public void onVideoSizeChanged(@NonNull androidx.media3.common.VideoSize size) {
                fitPortraitVideo();
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                showPlaybackControls();
                sync();
            }

            @Override
            public void onPositionDiscontinuity(@NonNull Player.PositionInfo oldPosition,
                                                @NonNull Player.PositionInfo newPosition, int reason) {
                speech.stop();
                bufferedSpeech.seek();
                if (reason == Player.DISCONTINUITY_REASON_SEEK
                        || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    bufferedSpeech.prioritizeAfterSeek(newPosition.positionMs,
                            session.timeline.at(newPosition.positionMs));
                }
                session.captionBuffer.prioritize();
                sync();
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED) {
                    recoverReclaimedDecoder(error);
                    return;
                }
                showStatus(ui("player.play_failed", "code", error.getErrorCodeName()));
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) {
                    savePlaybackSession();
                    if (!hasVideo) updateResumeVideo();
                }
                if (state != Player.STATE_READY) return;
                if (currentVideo != null) {
                    sessionStore.saveDuration(currentVideo, currentDurationRevision, player.getDuration());
                }
                if (work.pendingRecentGrantFlags >= 0 && currentVideo != null) {
                    persistReadPermission(currentVideo, work.pendingRecentGrantFlags);
                    work.pendingRecentGrantFlags = -1;
                    if (!work.playbackHistoryCleared) {
                        sessionStore.recordOpened(currentVideo, session.videoName);
                    }
                    if (!hasVideo) updateResumeVideo();
                }
                if (ui(DECODER_RECLAIMED_KEY).contentEquals(status.getText())) showStatus("");
            }

            @Override public void onEvents(@NonNull Player source, @NonNull Player.Events events) {
                updatePlaybackLanguages();
            }
        });
        updateControls(null);
        if (session.videoUri() != null && (!"file".equals(session.videoUri().getScheme())
                || isSavedFileAvailable(session.videoUri()))) {
            PlaybackSessionStore.Snapshot retained = new PlaybackSessionStore.Snapshot(session.videoUri(),
                    session.identity(), work.position, session.completedSource(), session.completedTarget(),
                    new ArrayList<>(session.completedCues()));
            retained.transcriptOrigin = session.transcriptOrigin();
            retained.name = session.videoName;
            openVideo(retained.uri, retained, false, 0);
            updateControls(work.status());
        } else updateResumeVideo();
        TdJsonTelegramSessionClient retainedTelegram = videoDownloads.takeDetachedTelegram();
        if (retainedTelegram != null) startTelegramSession(retainedTelegram, true);
        else restoreTelegramSession();
        Bundle telegramState = state == null ? null : state.getBundle("telegramContent");
        if (VideoDownloadBackground.OPEN.equals(getIntent().getAction())
                || ModelDownloadBackground.OPEN.equals(getIntent().getAction())) {
            handleIncomingIntent(getIntent());
        } else if (telegramState != null) {
            telegramContent().restoreState(telegramState);
        } else if (state == null) {
            handleIncomingIntent(getIntent());
        } else if (getIntent().getType() != null && getIntent().getType().startsWith("video/")) {
            handleSharedVideoIntent(getIntent());
        }
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent != null && ModelDownloadBackground.OPEN.equals(intent.getAction())) {
            intent.setAction(null);
            ModelTab tab = ModelTab.forDownload(ModelDownloadBackground.requestedModel(intent));
            showModels(tab != null ? tab : ModelTab.RECOGNITION, null);
            return;
        }
        if (intent != null && VideoDownloadBackground.OPEN.equals(intent.getAction())) {
            intent.setAction(null);
            String name = intent.getStringExtra(VideoDownloadBackground.FILE);
            if (name != null) {
                for (File file : videoStore.list()) {
                    if (file.getName().equals(name)) {
                        openSavedVideo(file);
                        return;
                    }
                }
            }
            videoDownloads.show();
            return;
        }
        if (intent != null && VideoWorkService.OPEN_WORK.equals(intent.getAction())) {
            long finishedAt = intent.getLongExtra(VideoWorkService.FINISHED_AT, 0L);
            intent.setAction(null);
            if (finishedAt == 0L) {
                if (session.runningTask != null) showTaskVideo();
                else if (activeImprovement != null) showImprovementDetails(activeImprovement);
            } else {
                for (VideoWork.Result result : work.taskHistory()) {
                    if (result.finishedAt == finishedAt) {
                        openTaskResult(result);
                        break;
                    }
                }
            }
            return;
        }
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) {
            handleSharedVideoIntent(intent);
            return;
        }
        Uri link = intent.getData();
        intent.setAction(null);
        if (link != null && ("https".equals(link.getScheme()) || "http".equals(link.getScheme()))) {
            telegramContent().openAddress(link.toString());
        }
    }

    private void handleSharedVideoIntent(Intent intent) {
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())
                && "text/plain".equals(intent.getType())) {
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (shared == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
                shared = intent.getClipData().getItemAt(0).getText();
            }
            intent.setAction(null);
            telegramContent().share(shared);
            return;
        }
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())
                || intent.getType() == null || !intent.getType().startsWith("video/")) return;
        Uri media = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri.class);
        if (media == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0)
            media = intent.getClipData().getItemAt(0).getUri();
        if (media == null) return;
        final Uri shared = media;
        ++openRequest; // Do not restore a previous playback session over the incoming video.
        new PlayerAppearance.DialogBuilder(this, settings).setTitle(ui("player.import_shared"))
                .setMessage(ui("player.import_shared_confirm"))
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("player.import_video"), (dialog, which) -> {
                    showStatus(ui("player.importing_shared"));
                    new SharedVideoImporter(this).importVideo(shared, (file, error) -> {
                        if (destroyed) return;
                        if (error != null) {
                            showVideoDownloadError(error.getMessage());
                            return;
                        }
                        refreshVisibleStorage();
                        new PlayerAppearance.DialogBuilder(this, settings).setTitle(ui("player.video_saved"))
                                .setMessage(videoStore.displayName(file)).setNegativeButton(ui("common.close"), null)
                                .setPositiveButton(ui("home.open"), (d, w) -> openSavedVideo(file)).show();
                    });
                }).show();
    }

    private LinearLayout buildContent() {
        LinearLayout root = column();
        root.setBackgroundColor(PlayerAppearance.color(this, android.R.attr.colorBackground));
        if (android.os.Build.VERSION.SDK_INT >= 29) root.setForceDarkAllowed(false);
        ViewCompat.setOnApplyWindowInsetsListener(root, MainActivity::applySystemInsets);
        chrome = row(root);
        int controlInset = dp(PlayerAppearance.HORIZONTAL_INSET_DP);
        chrome.setPaddingRelative(controlInset, 0, controlInset, 0);
        chrome.setGravity(Gravity.CENTER_VERTICAL);
        playerBack = iconButton(chrome, R.drawable.ic_navigation_back,
                ui("common.back"), false, this::handlePlayerBack);
        title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorPrimary));
        title.setTextSize(settings.textSize(16));
        title.setSingleLine();
        title.setMinHeight(dp(PlayerAppearance.MIN_TOUCH_DP));
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.setPadding(dp(8), 0, dp(4), 0);
        android.util.TypedValue titleFeedback = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, titleFeedback, true)) {
            title.setForeground(AppCompatResources.getDrawable(this, titleFeedback.resourceId));
        }
        title.setOnClickListener(view -> {
            if (hasVideo) showVideoFileInfo();
            else showBuildSettings(new AppBuildInfo(this), true);
        });
        chrome.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        homeLogo = sizedDrawable(this, R.drawable.ic_home_logo, dp(28));
        title.setCompoundDrawablePadding(dp(10));
        optionsMenu = iconButton(chrome, R.drawable.ic_control_more, ui("common.options"), false, null);
        optionsMenu.setOnClickListener(anchor -> {
            if (!hasVideo) {
                showSettings();
                return;
            }
            PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
            if (hasVideo) {
                popup.add(ui("player.processing")).setOnMenuItemClickListener(item -> {
                    showVideoProcessing();
                    return true;
                });
                VideoSession.AudioTrack audio = bufferedAudioTrack();
                if (audio != null && !session.busy) {
                    popup.add(ui("settings.speech_language")).setOnMenuItemClickListener(item -> {
                        chooseTrack(true);
                        return true;
                    });
                    popup.add(ui("lid.retry")).setOnMenuItemClickListener(item -> {
                        if (detector() == null) {
                            showModels(ModelTab.RECOGNITION, null);
                        } else if (!languageProbe.running()) {
                            storageMessage(ui("lid.running"));
                            probe(audio, code -> storageMessage(detectionLabel(code)));
                        }
                        return true;
                    });
                }
                popup.add(ui("player.orientation")).setOnMenuItemClickListener(item -> {
                    showPlaybackOrientation();
                    return true;
                });
            }
            popup.add(1, ui("home.open")).setOnMenuItemClickListener(item -> {
                showVideoSources();
                return true;
            });
            popup.show();
        });

        playbackArea = column();
        playbackArea.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> fitPortraitVideo());
        root.addView(playbackArea, new LinearLayout.LayoutParams(-1, 0, 1));
        surface = new FrameLayout(this);
        playbackArea.addView(surface);
        PlayerView view = new PlayerView(this);
        playerView = view;
        view.setControllerShowTimeoutMs(0);
        view.setControllerHideOnTouch(false);
        surface.addView(view, new FrameLayout.LayoutParams(-1, -1));
        playbackLanguages = new PlaybackLanguageLabel(this, settings);
        surface.addView(playbackLanguages, playbackLanguages.overlayLayout());

        if (home != null) home.close();
        home = new PlayerHomeView(this, settings, this::showVideoSources,
                this::resumeRecentVideo, this::showRecentVideoOptions);
        empty = home;
        surface.addView(empty, new FrameLayout.LayoutParams(-1, -1));

        subtitle = createSubtitleView();
        FrameLayout.LayoutParams overlay = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        surface.addView(subtitle, overlay);
        subtitle.setVisibility(View.GONE);
        View controller = view.findViewById(androidx.media3.ui.R.id.exo_controller);
        View fullscreenControl = view.findViewById(androidx.media3.ui.R.id.exo_fullscreen);
        View playbackSettings = view.findViewById(androidx.media3.ui.R.id.exo_settings);
        if (fullscreenControl != null && playbackSettings != null
                && fullscreenControl.getParent() instanceof LinearLayout
                && fullscreenControl.getParent() == playbackSettings.getParent()) {
            LinearLayout controls = (LinearLayout) fullscreenControl.getParent();
            controls.removeView(fullscreenControl);
            controls.addView(fullscreenControl, controls.indexOfChild(playbackSettings));
        }
        view.setFullscreenButtonClickListener(this::setFullscreen);
        view.setFullscreenButtonState(fullscreen);
        if (controller != null) styleMediaControls(controller);
        if (fullscreenControl instanceof ImageButton && playbackSettings instanceof ImageButton) {
            ImageButton settingsButton = (ImageButton) playbackSettings;
            settingsButton.setImageResource(R.drawable.ic_control_settings);
            PlayerAppearance.stylePlaybackOption((ImageButton) fullscreenControl, settings);
            PlayerAppearance.stylePlaybackOption(settingsButton, settings);
            ViewGroup.MarginLayoutParams fullscreenSpacing =
                    (ViewGroup.MarginLayoutParams) fullscreenControl.getLayoutParams();
            fullscreenSpacing.setMarginEnd(dp(8));
            fullscreenControl.setLayoutParams(fullscreenSpacing);
            ViewGroup.MarginLayoutParams settingsSpacing =
                    (ViewGroup.MarginLayoutParams) settingsButton.getLayoutParams();
            settingsSpacing.setMarginStart(0);
            settingsSpacing.setMarginEnd(dp(8));
            settingsButton.setLayoutParams(settingsSpacing);
        }
        View minimalFullscreen = view.findViewById(androidx.media3.ui.R.id.exo_minimal_fullscreen);
        if (controller != null && fullscreenControl != null && minimalFullscreen instanceof ImageButton) {
            PlayerAppearance.stylePlaybackOption((ImageButton) minimalFullscreen, settings);
            controller.getViewTreeObserver().addOnPreDrawListener(() -> {
                boolean showMinimal = !fullscreenControl.isShown();
                int visibility = showMinimal ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                        : View.IMPORTANT_FOR_ACCESSIBILITY_NO;
                if (minimalFullscreen.getImportantForAccessibility() != visibility) {
                    minimalFullscreen.setImportantForAccessibility(visibility);
                    minimalFullscreen.setAlpha(showMinimal ? 1f : 0f);
                    minimalFullscreen.setClickable(showMinimal);
                    minimalFullscreen.setFocusable(showMinimal);
                }
                return true;
            });
        }
        centerPlaybackControls = view.findViewById(androidx.media3.ui.R.id.exo_center_controls);
        playbackControlsScrim = view.findViewById(androidx.media3.ui.R.id.exo_controls_background);
        playbackBottomScrim = null;
        if (lightTheme && controller instanceof PlayerControlView) {
            playbackBottomScrim = new View(this);
            playbackBottomScrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.TRANSPARENT, 0xCC000000, 0xCC000000}));
            ((PlayerControlView) controller).addView(playbackBottomScrim, 0,
                    new FrameLayout.LayoutParams(-1, dp(132), Gravity.BOTTOM));
            View contentFrame = view.findViewById(androidx.media3.ui.R.id.exo_content_frame);
            View.OnLayoutChangeListener updateScrim = (v, l, t, r, b, ol, ot, or, ob) -> {
                if (view == playerView) updatePlaybackScrimBounds();
            };
            contentFrame.addOnLayoutChangeListener(updateScrim);
            playbackControlsScrim.addOnLayoutChangeListener(updateScrim);
        }
        updatePlaybackBackground();
        view.setOnClickListener(tapped -> {
            if (keepsPlaybackBarVisible()) showPlaybackControls();
        });
        if (controller instanceof PlayerControlView) {
            ((PlayerControlView) controller).setAnimationEnabled(false);
        }
        View bottomBar = view.findViewById(androidx.media3.ui.R.id.exo_bottom_bar);
        View progressBar = view.findViewById(androidx.media3.ui.R.id.exo_progress);
        if (progressBar != null
                && progressBar.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams progressLayout = (FrameLayout.LayoutParams) progressBar.getLayoutParams();
            // Media3 reserves half the dragged thumb width at each end of the track.
            int thumbSize = getResources().getDimensionPixelSize(
                    R.dimen.player_progress_dragged_thumb_size);
            int trackMargin = controlInset - (thumbSize + 1) / 2;
            progressLayout.setMarginStart(trackMargin);
            progressLayout.setMarginEnd(trackMargin);
            progressBar.setLayoutParams(progressLayout);
        }
        TextView captionView = subtitle;
        Runnable positionSubtitle = () -> {
            int margin = dp(8);
            if (controller != null && controller.getVisibility() == View.VISIBLE) {
                if (bottomBar != null) margin += bottomBar.getHeight();
                if (progressBar != null) margin += progressBar.getHeight();
            }
            if (overlay.bottomMargin != margin) {
                overlay.bottomMargin = margin;
                captionView.requestLayout();
            }
        };
        view.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) visibility -> {
            positionSubtitle.run();
            if (view == playerView && shortcuts != null) {
                if (visibility == View.VISIBLE) setCenterControlsVisible(true);
                updateChromeVisibility();
                scheduleControlHide();
            }
        });
        surface.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionSubtitle.run());

        playbackFooter = column();
        playbackFooter.setPaddingRelative(controlInset, 0, controlInset, 0);
        root.addView(playbackFooter, new LinearLayout.LayoutParams(-1, -2));
        feedback = row(playbackFooter);
        feedback.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout feedbackContent = column();
        LinearLayout.LayoutParams feedbackParams = new LinearLayout.LayoutParams(0, -2, 1);
        feedback.addView(feedbackContent, feedbackParams);
        progressLabel = new TextView(this);
        progressLabel.setTextSize(settings.textSize(12));
        progressLabel.setOnClickListener(label -> {
            if (session.runningTask != null) showTaskDetails(null, null, null);
        });
        feedbackContent.addView(progressLabel, new LinearLayout.LayoutParams(-1, -2));
        status = new TextView(this);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setTextSize(settings.textSize(12));
        feedbackContent.addView(status, new LinearLayout.LayoutParams(-1, -2));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(-1, dp(4));
        progressParams.topMargin = dp(6);
        feedbackContent.addView(progress, progressParams);
        manageStorageStatus = iconButton(feedback, R.drawable.ic_control_info, ui("settings.storage"),
                false, this::openStorageFromDownload);
        manageStorageStatus.setVisibility(View.GONE);
        statusDetails = compactButton(feedback, ui("common.details"), () -> {
            String message = status.getText().toString();
            AlertDialog.Builder details = new PlayerAppearance.DialogBuilder(this, settings)
                    .setTitle(ui("player.processing_status")).setMessage(message).setNegativeButton(ui("common.close"), null);
            if (statusLowSpace) {
                details.setPositiveButton(ui("storage.manage"), (dialog, which) -> openStorageFromDownload());
            }
            showSheet(details);
        });
        statusDetails.setVisibility(View.GONE);
        dismissStatus = iconButton(feedback, R.drawable.ic_control_cancel, ui("common.dismiss"),
                false, () -> showStatus(""));
        jumpToTranslation = iconButton(feedback, R.drawable.ic_control_follow_translation,
                ui("player.jump_to_translation"), false, this::jumpToActiveTranslation);
        jumpToTranslation.setVisibility(View.GONE);
        cancel = PlayerAppearance.taskCancelButton(this);
        cancel.setOnClickListener(button -> cancelVideoTask());
        feedback.addView(cancel, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout bufferNotice = column();
        root.addView(bufferNotice, root.indexOfChild(playbackFooter), new LinearLayout.LayoutParams(-1, -2));
        bufferNotice.setPaddingRelative(dp(8), 0, dp(8), 0);
        captionBufferNoticeRow = bufferNotice;
        LinearLayout bufferRow = row(bufferNotice);
        bufferRow.setGravity(Gravity.CENTER_VERTICAL);
        captionBufferNotice = new TextView(this);
        captionBufferNotice.setTextSize(settings.textSize(12));
        captionBufferNotice.setOnClickListener(v -> showBufferTask());
        captionBufferNoticeMilestone = null;
        bufferRow.addView(captionBufferNotice, new LinearLayout.LayoutParams(0, -2, 1));
        playWithoutCaptionBuffer = iconButton(bufferRow, R.drawable.ic_home_play,
                ui("player.buffer_play_now"), false, this::startBufferedPlayback);
        cancelCaptionBufferWait = iconButton(bufferRow, R.drawable.ic_control_cancel,
                ui("player.buffer_cancel_wait"), false, this::cancelCaptionPrebuffer);
        captionBufferAction = compactButton(row(bufferNotice), ui("common.retry"), this::handleCaptionBufferIssue);
        bufferNotice.setVisibility(View.GONE);
        actions = column();
        playbackFooter.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        missingTranslationNotice = new TextView(this);
        missingTranslationNotice.setTextSize(settings.textSize(12));
        missingTranslationNotice.setCompoundDrawablePadding(dp(4));
        PlayerAppearance.StatusIcon.WARNING.apply(missingTranslationNotice);
        missingTranslationNotice.setPaddingRelative(dp(8), 0, dp(8), 0);
        missingTranslationNotice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        actions.addView(missingTranslationNotice);
        LinearLayout actionButtons = row(actions);
        primary = button(actionButtons, ui("transcript.create"), this::primaryAction);
        stylePrimaryButton(primary);
        repairMissingTranslation = button(actionButtons, ui("transcript.continue_translation"), this::retryMissingTranslations);
        skipMissingTranslation = button(actionButtons, ui("common.skip"), () -> {
            skippedTranslationVersion = session.transcriptVersion();
            showStatus("");
            updateControls(null);
        });
        shortcuts = row(playbackFooter);
        subtitlesButton = iconButton(shortcuts, R.drawable.ic_control_captions, ui("player.subtitles"), true, () -> cycleMode(false));
        speechButton = iconButton(shortcuts, R.drawable.ic_control_mute, ui("transcript.speak"), true, () -> cycleMode(true));
        transcript = iconButton(shortcuts, R.drawable.ic_control_transcript, ui("transcript.open"), true,
                this::toggleTranscript);
        transcript.setText(ui("transcript.label"));
        buildTranscript(playbackArea);
        updatePlaybackLayout();
        return root;
    }

    private void styleMediaControls(View view) {
        int id = view.getId();
        if (view instanceof ImageButton
                || id == androidx.media3.ui.R.id.exo_rew || id == androidx.media3.ui.R.id.exo_ffwd
                || id == androidx.media3.ui.R.id.exo_rew_with_amount
                || id == androidx.media3.ui.R.id.exo_ffwd_with_amount) {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            params.width = dp(48);
            params.height = dp(48);
            View spacingTarget = (id == androidx.media3.ui.R.id.exo_rew_with_amount
                    || id == androidx.media3.ui.R.id.exo_ffwd_with_amount)
                    && view.getParent() instanceof FrameLayout ? (View) view.getParent() : view;
            if (spacingTarget.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams spacing = (ViewGroup.MarginLayoutParams) spacingTarget.getLayoutParams();
                int gap = dp(PlayerAppearance.CONTROL_GAP_DP);
                spacing.setMarginStart(gap / 2);
                spacing.setMarginEnd(gap - gap / 2);
                spacingTarget.setLayoutParams(spacing);
            }
            view.setLayoutParams(params);
            int bottomPadding = view.getPaddingBottom();
            PlayerAppearance.styleVideoControl(view, settings);
            if (view instanceof ImageButton) {
                view.setPadding(dp(10), dp(10), dp(10), dp(10));
            } else {
                // Media3 draws the seek arrow in the foreground and the amount at the bottom.
                view.setPadding(0, 0, 0, bottomPadding);
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) styleMediaControls(group.getChildAt(i));
        }
    }

    private void fitPortraitVideo() {
        if (surface == null || transcriptPanel == null) return;
        boolean wide = getResources().getConfiguration().screenWidthDp >= 600;
        androidx.media3.common.VideoSize video = player.getVideoSize();
        int height = wide ? -1 : 0;
        float weight = 2;
        if (!wide && hasVideo && !fullscreen && orientation == Configuration.ORIENTATION_PORTRAIT
                && transcriptPanel.getVisibility() != View.VISIBLE
                && video.width > 0 && video.height > 0) {
            float aspect = video.width * video.pixelWidthHeightRatio / video.height;
            if (aspect > 1f) {
                int desired = Math.round(playbackArea.getWidth() / aspect) + dp(104);
                if (playbackArea.getWidth() > 0 && desired < playbackArea.getHeight()) {
                    height = desired;
                    weight = 0;
                }
            }
        }
        playbackArea.setGravity(weight == 0 ? Gravity.CENTER_VERTICAL : Gravity.TOP);
        int width = wide ? 0 : -1;
        if (surface.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams current = (LinearLayout.LayoutParams) surface.getLayoutParams();
            if (current.width == width && current.height == height && current.weight == weight) return;
        }
        surface.setLayoutParams(new LinearLayout.LayoutParams(width, height, weight));
    }


    private static final int TRANSCRIPT_INSET_DP = 16;

    private LinearLayout.LayoutParams transcriptPanelLayout(boolean wide) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(wide ? 0 : -1, wide ? -1 : 0, 1);
        int inset = dp(TRANSCRIPT_INSET_DP);
        layout.setMarginStart(inset);
        layout.setMarginEnd(inset);
        return layout;
    }

    private void updatePlaybackLayout() {
        boolean wide = getResources().getConfiguration().screenWidthDp >= 600;
        boolean landscape = orientation == Configuration.ORIENTATION_LANDSCAPE;
        boolean compactFooter = landscape && wide;
        playbackArea.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        fitPortraitVideo();
        transcriptPanel.setLayoutParams(transcriptPanelLayout(wide));
        playbackFooter.setOrientation(compactFooter ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        playbackFooter.setGravity(Gravity.CENTER_VERTICAL);
        feedback.setLayoutParams(new LinearLayout.LayoutParams(compactFooter ? 0 : -1, -2, compactFooter ? 1 : 0));
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(compactFooter ? -2 : -1, -2);
        int controlGap = dp(PlayerAppearance.CONTROL_GAP_DP);
        if (compactFooter) {
            actionsParams.setMarginEnd(controlGap);
        } else {
            actionsParams.bottomMargin = controlGap;
        }
        actions.setLayoutParams(actionsParams);
        shortcuts.setLayoutParams(new LinearLayout.LayoutParams(compactFooter ? 0 : -1, -2, compactFooter ? 2 : 0));
        status.setSingleLine(landscape);
        status.setEllipsize(landscape ? TextUtils.TruncateAt.END : null);
        playerView.setControllerHideOnTouch((landscape || fullscreen) && !transcriptPanel.isShown());
    }

    void toggleVideoOrientation() {
        setRequestedOrientation(orientation == Configuration.ORIENTATION_LANDSCAPE
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void showPlaybackOrientation() {
        int[] modes = {ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE};
        int selected = 0;
        for (int i = 1; i < modes.length; i++) {
            if (modes[i] == getRequestedOrientation()) selected = i;
        }
        new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("player.orientation"))
                .setSingleChoiceItems(new String[]{ui("settings.system"), ui("player.portrait"), ui("player.landscape")}, selected,
                        (dialog, which) -> {
                            dialog.dismiss();
                            setRequestedOrientation(modes[which]);
                        })
                .setNegativeButton(ui("common.close"), null)
                .show();
    }

    private void toggleTranscript() {
        boolean visible = !transcriptPanel.isShown();
        setTranscriptVisible(visible);
        if (visible) {
            resumeFollowing();
            markVisibleResult();
        }
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    Button compactButton(LinearLayout parent, CharSequence label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(48)); // Maintain an accessible touch target.
        button.setMinimumHeight(dp(48));
        PlayerAppearance.styleButton(button, false, settings);
        int horizontalPadding = dp(settings.controlSpacing(8));
        int verticalPadding = dp(settings.controlSpacing(4));
        button.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding);
        if (action != null) button.setOnClickListener(v -> action.run());
        boolean stacked = parent.getOrientation() == LinearLayout.VERTICAL;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(stacked ? -1 : -2, -2);
        if (stacked) {
            int gap = dp(PlayerAppearance.CONTROL_GAP_DP);
            params.setMargins(0, gap / 2, 0, gap - gap / 2);
        } else {
            PlayerAppearance.spaceControls(parent);
        }
        button.setGravity(stacked && parent.getGravity() != Gravity.CENTER
                ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.CENTER);
        parent.addView(button, params);
        return button;
    }

    private Button iconButton(LinearLayout row, int icon, String description, boolean weighted, Runnable action) {
        Button button = new Button(this);
        // Keep a 48dp icon touch target for accessibility in compact mode.
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        PlayerAppearance.styleButton(button, weighted ? PlayerAppearance.ButtonRole.SECONDARY
                : PlayerAppearance.ButtonRole.UTILITY, settings);
        int horizontalPadding = dp(settings.controlSpacing(8));
        int verticalPadding = dp(settings.controlSpacing(4));
        button.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding);
        button.setGravity(Gravity.CENTER);
        button.setAllCaps(false);

        if (weighted) {
            setControlIcon(button, icon, settings.textSize(20));
        } else {
            // Center the icon without reserving space for an empty line of text.
            setUtilityIcon(button, icon);
        }
        describeControl(button, description);
        if (action != null) button.setOnClickListener(view -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(weighted ? 0 : dp(48),
                weighted ? -2 : dp(48), weighted ? 1 : 0);
        PlayerAppearance.spaceControls(row);
        row.addView(button, params);
        return button;
    }

    private void setUtilityIcon(Button button, int icon) {
        android.graphics.drawable.Drawable drawable = AppCompatResources.getDrawable(this, icon);
        if (drawable != null) {
            drawable = drawable.mutate();
            drawable.setTintList(PlayerAppearance.iconRole(icon).tint(this));
        }
        button.setForeground(drawable);
        button.setForegroundGravity(Gravity.CENTER);
    }

    private void stylePrimaryButton(Button button) {
        PlayerAppearance.styleButton(button, true, settings);
    }

    private void setLeadingIcon(Button button, int icon) {
        PlayerAppearance.setLeadingIcon(button, icon, PlayerAppearance.iconRole(icon).tint(this), 0);
        button.setCompoundDrawablePadding(dp(8));
    }

    private void describeControl(Button button, String description) {
        button.setContentDescription(description);
        button.setTooltipText(description);
    }

    private void updateModeIcon(Button button, int icon, String label, CueTimeline.Mode mode) {
        setControlIcon(button, icon, settings.textSize(20));
        TextViewCompat.setCompoundDrawableTintList(button, PlayerAppearance.controlIconTint(button.getContext()));
        button.setSelected(button.isEnabled() && mode != CueTimeline.Mode.OFF);
        List<String> modes = modeLabels();
        button.setText(modes.get(button.isEnabled() ? mode.ordinal() : CueTimeline.Mode.OFF.ordinal()));
        describeControl(button, ui("player.mode_description", "label", label, "mode",
                button.isEnabled() ? modes.get(mode.ordinal()) : ui("recent.no_transcript")));
    }

    private void setControlIcon(Button button, int icon, int size) {
        android.graphics.drawable.Drawable drawable = sizedDrawable(button.getContext(), icon, dp(size));
        TextViewCompat.setCompoundDrawableTintList(button, PlayerAppearance.iconRole(icon).tint(button.getContext()));
        button.setCompoundDrawablesRelative(null, drawable, null, null);
    }

    private static android.graphics.drawable.Drawable sizedDrawable(android.content.Context context, int icon, int size) {
        android.graphics.drawable.Drawable drawable = AppCompatResources.getDrawable(context, icon);
        if (drawable == null) return null;
        drawable = drawable.mutate();
        drawable.setBounds(0, 0, size, size);
        return drawable;
    }

    private void setTranscriptVisible(boolean visible) {
        transcriptPanel.setVisibility(visible ? View.VISIBLE : View.GONE);
        playerView.setControllerHideOnTouch(!visible && (fullscreen || orientation == Configuration.ORIENTATION_LANDSCAPE));
        updateTranslationNoticeVisibility();
        if (visible) showPlaybackControls();
        fitPortraitVideo();
        transcript.setSelected(visible);
        describeControl(transcript, visible ? ui("transcript.close") : ui("transcript.open"));
        scheduleControlHide();
    }

    private void showVideoSources() {
        OpenSourceSheet sheet = new OpenSourceSheet(this, settings, ui("home.open"), ui("common.close"));
        addVideoSource(sheet, ui("player.device_file"), R.drawable.ic_control_open, this::openPicker);
        addVideoSource(sheet, ui("player.open_url"), R.drawable.ic_control_open, this::showDownloadDialog);
        addVideoSource(sheet, ui("player.open_telegram_link"), R.drawable.ic_control_telegram,
                () -> telegramContent().input());
        addVideoSource(sheet, ui("player.saved"), R.drawable.ic_control_library, this::showSavedVideos);
        sheet.show();
    }

    private void addVideoSource(OpenSourceSheet sheet, String label, int icon, Runnable action) {
        sheet.addAction(label, icon, false, () -> {
            sheet.dismiss();
            action.run();
        });
    }

    private void showDownloadDialog() {
        videoDownloads.show();
    }

    private void restoreTelegramSession() {
        TelegramApiCredentialStore.Credentials config =
                new TelegramApiCredentialStore(this).load();
        if (config == null) return;
        TdJsonTelegramSessionClient restored =
                new TdJsonTelegramSessionClient(this, config.apiId, config.apiHash);
        if (!restored.isNativeAvailable()) return;
        startTelegramSession(restored, true);
    }

    private void startTelegramSession(TdJsonTelegramSessionClient client, boolean restore) {
        telegramSession = client;
        restoringTelegram = restore;
        telegramConnectionError = null;
        lastTelegramState = null;
        telegramRequestPending = true;
        refreshTelegramSettings();
        client.start(state -> {
            if (!destroyed && telegramSession == client) onTelegramAuthState(state);
        }, error -> {
            if (destroyed || telegramSession != client || error == null) return;
            telegramRequestPending = false;
            telegramConnectionError = error;
            refreshTelegramSettings();
            reportTelegramConnectionError(error);
        });
    }

    private void showTelegramAccount() {
        if (telegramRequestPending || telegramLogoutPending) return;
        if (isTelegramConnected()) {
            confirmTelegramLogout();
            return;
        }
        if (telegramSession != null && telegramSession.isNativeAvailable()) {
            if (telegramConnectionError == null && showTelegramCredential(telegramSession.authorizationState())) return;
            new PlayerAppearance.DialogBuilder(this, settings)
                    .positiveRole(PlayerAppearance.ButtonRole.CONFIRM_DELETE).setTitle(ui("settings.telegram"))
                    .setMessage(ui("telegram.api_reconfigure"))
                    .setNegativeButton(ui("common.close"), null)
                    .setPositiveButton(ui("telegram.clear_api"), (d, w) -> {
                        new TelegramApiCredentialStore(this).clear();
                        if (telegramSession instanceof TdJsonTelegramSessionClient)
                            ((TdJsonTelegramSessionClient) telegramSession).closeTransport();
                        telegramSession = null;
                        lastTelegramState = null;
                        telegramConnectionError = null;
                        refreshTelegramSettings();
                    }).show();
            return;
        }
        TdJsonTelegramSessionClient probe = new TdJsonTelegramSessionClient(this, 0, "");
        if (!probe.isNativeAvailable()) {
            boolean supportsTdlibAbi = android.os.Process.is64Bit()
                    && java.util.Arrays.asList(android.os.Build.SUPPORTED_64_BIT_ABIS).contains("arm64-v8a");
            new PlayerAppearance.DialogBuilder(this, settings)
                    .setTitle(supportsTdlibAbi ? ui("telegram.native_error") : ui("telegram.unsupported"))
                    .setMessage(supportsTdlibAbi
                            ? ui("telegram.native_error_detail")
                            : ui("telegram.unsupported_detail"))
                    .setNegativeButton(ui("common.close"), null).show();
            return;
        }

        LinearLayout form = column();
        EditText id = new EditText(this);
        id.setHint(ui("telegram.api_id_hint"));
        id.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        form.addView(id);
        EditText hash = new EditText(this);
        hash.setHint(ui("telegram.api_hash_hint"));
        hash.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(hash);
        new PlayerAppearance.DialogBuilder(this, settings).setTitle(ui("telegram.connect"))
                .setMessage(ui("telegram.api_help"))
                .setView(form).setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.continue"), (dialog, which) -> {
                    int apiId;
                    try {
                        apiId = Integer.parseInt(id.getText().toString().trim());
                        if (apiId <= 0) throw new NumberFormatException();
                    } catch (NumberFormatException invalid) {
                        showVideoDownloadError(ui("telegram.api_id_invalid"));
                        return;
                    }
                    String apiHash = hash.getText().toString().trim();
                    hash.setText("");
                    if (apiHash.length() != 32 || !apiHash.matches("[0-9a-fA-F]{32}")) {
                        showVideoDownloadError(ui("telegram.api_hash_invalid"));
                        return;
                    }
                    try {
                        new TelegramApiCredentialStore(this).save(apiId, apiHash);
                    } catch (Exception failure) {
                        showVideoDownloadError(ui("telegram.api_save_failed"));
                        return;
                    }
                    startTelegramSession(new TdJsonTelegramSessionClient(this, apiId, apiHash), false);
                }).show();
    }

    private void confirmTelegramLogout() {
        TelegramSessionClient client = telegramSession;
        new PlayerAppearance.DialogBuilder(this, settings)
                .positiveRole(PlayerAppearance.ButtonRole.SECONDARY).setTitle(ui("telegram.sign_out_confirm"))
                .setMessage(ui("telegram.sign_out_clear_api"))
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("telegram.logout"), (dialog, which) -> {
                    if (telegramSession != client || telegramRequestPending || telegramLogoutPending
                            || !isTelegramConnected()) return;
                    telegramLogoutPending = true;
                    refreshTelegramSettings();
                    client.logoutAndClearSession(error -> {
                        if (telegramSession != client) return;
                        telegramLogoutPending = false;
                        telegramRequestPending = false;
                        if (error == null) {
                            new TelegramApiCredentialStore(this).clear();
                            telegramSession = null;
                            lastTelegramState = null;
                            telegramConnectionError = null;
                        }
                        if (destroyed) return;
                        refreshTelegramSettings();
                        if (error != null) {
                            new PlayerAppearance.DialogBuilder(this, settings)
                                    .setMessage(ui("telegram.sign_out_error"))
                                    .setNegativeButton(ui("common.close"), null).show();
                        }
                    });
                }).show();
    }

    private void reportTelegramConnectionError(String message) {
        if (telegramSettingsStatus == null) showVideoDownloadError(message);
    }

    private boolean showTelegramCredential(TelegramAuthorizationFlow.State state) {
        switch (state) {
            case PHONE_REQUIRED:
                promptTelegramCredential(ui("telegram.phone_title"), ui("telegram.phone_hint"),
                        false, (value, callback) -> telegramSession.submitPhone(value, callback));
                return true;
            case CODE_REQUIRED:
                promptTelegramCredential(ui("telegram.code_title"), ui("telegram.code_hint"),
                        true, (value, callback) -> {
                            char[] code = value.toCharArray();
                            telegramSession.submitCode(code, callback);
                        });
                return true;
            case PASSWORD_REQUIRED:
                promptTelegramCredential(ui("telegram.two_step"), ui("telegram.two_step_hint"),
                        true, (value, callback) -> {
                            char[] password = value.toCharArray();
                            telegramSession.submitTwoStepPassword(password, callback);
                        });
                return true;
            default:
                return false;
        }
    }

    private void onTelegramAuthState(TelegramAuthorizationFlow.State state) {
        if (state == lastTelegramState) return;
        lastTelegramState = state;
        telegramRequestPending = state == TelegramAuthorizationFlow.State.INITIALIZING
                || state == TelegramAuthorizationFlow.State.LOGGING_OUT;
        telegramConnectionError = state == TelegramAuthorizationFlow.State.ERROR
                ? ui("telegram.init_failed") : null;
        refreshTelegramSettings();
        if (showTelegramCredential(state)) {
            restoringTelegram = false;
            return;
        }
        switch (state) {
            case READY:
                if (!restoringTelegram) showStatus(UiText.brief(UiText.label("telegram.authenticated")));
                videoDownloads.onTelegramReady();
                if (telegramContent != null) telegramContent.onReady();
                restoringTelegram = false;
                break;
            case ERROR:
                reportTelegramConnectionError(telegramConnectionError);
                break;
            case EMAIL_REQUIRED:
            case EMAIL_CODE_REQUIRED:
            case REGISTRATION_REQUIRED:
            case QR_CONFIRMATION_REQUIRED:
                new PlayerAppearance.DialogBuilder(this, settings).setTitle(ui("telegram.extra_auth"))
                        .setMessage(ui("telegram.extra_auth_help"))
                        .setNegativeButton(ui("common.close"), null).show();
                break;
            default:
                // INITIALIZING, LOGGING_OUT, CLOSED: no credential prompt.
                break;
        }
    }

    private interface TelegramCredentialSubmit {
        void submit(String value, TelegramSessionClient.Completion callback);
    }

    private void promptTelegramCredential(String title, String hint, boolean sensitive,
                                          TelegramCredentialSubmit action) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        if (sensitive) field.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new PlayerAppearance.DialogBuilder(this, settings).setTitle(title).setView(field)
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.confirm"), (dialog, which) -> {
                    String value = field.getText().toString().trim();
                    field.setText("");
                    telegramRequestPending = true;
                    refreshTelegramSettings();
                    action.submit(value, error -> {
                        if (destroyed) return;
                        telegramRequestPending = false;
                        refreshTelegramSettings();
                        if (error != null) showVideoDownloadError(error);
                    });
                }).show();
    }

    void openTelegramBot(TelegramLink link) {
        if (!tryOpenTelegramApp(Uri.parse(link.botDeepLink()))) openTelegramPost(link.source.url);
    }

    private boolean tryOpenTelegramApp(Uri link) {
        Intent view = new Intent(Intent.ACTION_VIEW, link);
        view.addCategory(Intent.CATEGORY_BROWSABLE);
        for (String packageName : new String[]{"org.telegram.messenger", "org.telegram.messenger.web",
                "org.thunderdog.challegram"}) {
            try {
                startActivity(view.setPackage(packageName));
                return true;
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                // Try the next Telegram app before offering the HTTPS link.
            }
        }
        return false;
    }

    void openTelegramPost(java.net.URL post) {
        Uri link = Uri.parse(post.toExternalForm());
        if (tryOpenTelegramApp(link)) return;
        try {
            Intent view = new Intent(Intent.ACTION_VIEW, link);
            view.addCategory(Intent.CATEGORY_BROWSABLE);
            Intent chooser = Intent.createChooser(view, ui("player.open_telegram_link"));
            chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                    new android.content.ComponentName[]{getComponentName()});
            startActivity(chooser);
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(this, ui("telegram.no_link_handler"), Toast.LENGTH_LONG).show();
        }
    }
    private void showVideoDownloadError(String message) {
        AlertDialog.Builder builder = new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("player.download_error")).setMessage(displayFailure(message)).setNegativeButton(ui("common.close"), null);
        if (StorageSpace.isLowSpace(message)) {
            builder.setPositiveButton(ui("settings.storage"), (dialog, which) -> openStorageFromDownload());
        }
        builder.show();
    }

    private void showSavedVideos() {
        showSavedVideos(false);
    }

    private void showSavedVideos(boolean bySize) {
        savedVideosDialog.show(file -> {
            if (bySize && settingsScreen != null) closeSettings();
            openSavedVideo(file);
        }, file -> {
            Uri uri = Uri.fromFile(file);
            boolean current = uri.equals(currentVideo);
            if (current && (hasVideo || session.busy)) return false;
            if (!file.delete()) return false;
            videoStore.forget(file);
            if (current) {
                player.clearMediaItems();
                languageProbe.reset();
                currentVideo = null;
                work.pendingRecentGrantFlags = -1;
            }
            sessionStore.removeRecent(uri);
            work.discardResults(uri, false);
            updateResumeVideo();
            return true;
        }, currentVideo, work.playbackHistoryCleared ? 0 : player.getCurrentPosition(),
                hasVideo || session.busy, bySize,
                () -> { if (bySize) refreshVisibleStorage(); });
    }

    private boolean isSavedFileAvailable(Uri uri) {
        return "file".equals(uri.getScheme()) && uri.getPath() != null && new File(uri.getPath()).isFile();
    }

    private boolean canResumeVideo(Uri uri) {
        return "file".equals(uri.getScheme()) ? isSavedFileAvailable(uri)
                : uri.equals(currentVideo) || hasPersistedRead(uri);
    }

    private void updateResumeVideo() {
        List<PlaybackSessionStore.RecentVideo> history = sessionStore.recentVideos();
        List<PlaybackSessionStore.RecentVideo> available = new ArrayList<>();
        for (PlaybackSessionStore.RecentVideo video : history) {
            if (canResumeVideo(video.uri)) available.add(video);
            if (available.size() == PlayerHomeView.RECENT_VIDEO_DISPLAY_LIMIT) break;
        }
        String target = settings.targetLanguage;
        home.bindRecent(available, history.isEmpty() ? null : this::showVideoHistory, uri -> uri.equals(currentVideo)
                        ? playbackHistoryPosition() : sessionStore.savedPosition(uri),
                sessionStore::recentDuration,
                uri -> sessionStore.savedStatus(uri, target),
                uri -> uri.equals(session.videoUri()) ? session.recentStatus(target) : null);
        updateHomeTask();
    }

    private void showRecentVideoOptions(View anchor, PlaybackSessionStore.RecentVideo video) {
        if (video.uri.equals(currentVideo) && video.uri.equals(session.videoUri())
                && !transcriptTaskRunning(video.uri)) {
            savePlaybackSession();
        }
        anchor.setEnabled(false);
        sessionStore.findStoredTranscript(video, entry -> {
            anchor.setEnabled(true);
            if (destroyed || !anchor.isAttachedToWindow() || !anchor.isShown()) return;
            PlayerPopupMenu menu = new PlayerPopupMenu(anchor, settings);
            menu.add(ui("home.continue_video")).setEnabled(canResumeVideo(video.uri))
                    .setOnMenuItemClickListener(item -> {
                        resumeRecentVideo(video.uri);
                        return true;
                    });
            menu.add(ui("file_info.title")).setOnMenuItemClickListener(item -> {
                showVideoFileInfo(video.uri, homeTaskName(video.uri, video.name));
                return true;
            });
            menu.add(1, PlayerAppearance.dangerLabel(this, ui("home.remove_history"))).setOnMenuItemClickListener(item -> {
                new PlayerAppearance.DialogBuilder(this, settings)
                        .setTitle(ui("home.remove_history"))
                        .setMessage(homeTaskName(video.uri, video.name))
                        .setNegativeButton(ui("common.cancel"), null)
                        .setPositiveButton(ui("home.remove_history"), (dialog, which) -> removeRecentHistory(video.uri))
                        .show();
                return true;
            });
            if (entry != null) {
                boolean enabled = work.transcriptMutation() == null && !transcriptTaskRunning(video.uri);
                if (entry.translated) {
                    addRecentTranscriptRemoval(menu, entry, "transcript.delete_translation", true, enabled);
                }
                addRecentTranscriptRemoval(menu, entry, "stored.delete_all", false, enabled);
            }
            menu.show();
        });
    }

    private void addRecentTranscriptRemoval(PlayerPopupMenu menu, PlaybackSessionStore.StoredTranscript entry,
                                            String actionKey, boolean translationOnly, boolean enabled) {
        menu.add(1, PlayerAppearance.dangerLabel(this, ui(actionKey))).setEnabled(enabled)
                .setOnMenuItemClickListener(item -> {
                    if (transcriptDeletionBlocked(entry.snapshot.uri)) return true;
                    String title = ui(!translationOnly && !entry.translated ? "stored.delete_transcript" : actionKey);
                    String detail = translationOnly ? "recent.delete_translation_detail"
                            : entry.translated ? "recent.delete_all_detail" : "recent.delete_transcript_detail";
                    String success = translationOnly ? "recent.translation_deleted"
                            : entry.translated ? "recent.transcript_and_translation_deleted" : "recent.transcript_deleted";
                    showTranscriptRemovalConfirmation(entry, translationOnly, title,
                            entry.snapshot.name + "\n\n" + ui(detail), success, () -> {});
                    return true;
                });
    }

    private void showVideoHistory() {
        LinearLayout list = form();
        AlertDialog dialog = historyDialog("home.video_history", list);
        for (PlaybackSessionStore.RecentVideo video : sessionStore.recentVideos()) {
            String name = homeTaskName(video.uri, video.name);
            boolean available = canResumeVideo(video.uri);
            boolean current = video.uri.equals(currentVideo);
            long position = current && !work.playbackHistoryCleared
                    ? playbackHistoryPosition() : sessionStore.savedPosition(video.uri);
            long duration = current && player.getDuration() > 0
                    ? player.getDuration() : sessionStore.recentDuration(video.uri);
            String playback = duration > 0
                    ? ui("home.history_playback", "position", SavedVideosDialog.formatPosition(position),
                            "duration", SavedVideosDialog.formatPosition(duration))
                    : position > 0 ? ui("player.resume_at", "time", SavedVideosDialog.formatPosition(position)) : "";
            LinearLayout row = historyRow();
            LinearLayout details = historyRowDetails(row, available ? () -> {
                dialog.dismiss();
                resumeRecentVideo(video.uri);
            } : null);
            historyLine(details, name, true).setEllipsize(TextUtils.TruncateAt.MIDDLE);
            if (!available) {
                historyStatus(details, ui("player.video_unavailable"), PlayerAppearance.StatusIcon.WARNING);
            }
            if (!playback.isEmpty()) historyLine(details, playback, false);
            RecentVideoStatus status = video.uri.equals(session.videoUri())
                    ? session.recentStatus(settings.targetLanguage) : null;
            if (status == null) status = sessionStore.savedStatus(video.uri, settings.targetLanguage);
            if (status != null) historyStatus(details, status.label(this), status.icon);

            Button actions = iconButton(row, R.drawable.ic_control_more,
                    ui("player.video_options", "name", name), false, null);
            actions.setOnClickListener(anchor -> {
                PlayerPopupMenu menu = new PlayerPopupMenu(anchor, settings);
                menu.add(ui("home.remove_history")).setOnMenuItemClickListener(item -> {
                    removeRecentHistory(video.uri);
                    list.removeView(row);
                    if (list.getChildCount() == 0) addVideoHistoryEmpty(list);
                    return true;
                });
                menu.show();
            });
            list.addView(row);
        }
        if (list.getChildCount() == 0) addVideoHistoryEmpty(list);
        showSheet(dialog);
    }

    private void addVideoHistoryEmpty(LinearLayout list) {
        TextView empty = historyLine(list, ui("home.video_history_empty"), false);
        empty.setPadding(0, dp(12), 0, dp(12));
        empty.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private AlertDialog historyDialog(String titleKey, LinearLayout list) {
        LinearLayout content = column();
        LinearLayout header = row(content);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPaddingRelative(dp(PlayerAppearance.HORIZONTAL_INSET_DP), 0, dp(8), 0);
        TextView heading = new TextView(this);
        heading.setText(ui(titleKey));
        heading.setTextSize(settings.textSize(18));
        heading.setTypeface(null, Typeface.BOLD);
        ViewCompat.setAccessibilityHeading(heading, true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        AlertDialog dialog = new PlayerAppearance.DialogBuilder(this, settings).setView(content).create();
        if ("home.task_history".equals(titleKey) && new TaskSelection(0).size() > 0) {
            iconButton(header, R.drawable.ic_control_delete, ui("task.clear_history"), false,
                    () -> confirmTasks(() -> {
                        dialog.dismiss();
                        new TaskSelection(0).clear();
                        showTaskHistory();
                    }));
        }
        iconButton(header, R.drawable.ic_file_info_close, ui("common.close"), false, dialog::dismiss);
        return dialog;
    }

    private LinearLayout historyRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(PlayerAppearance.CONTROL_GAP_DP);
        row.setLayoutParams(params);
        GradientDrawable background = new GradientDrawable();
        background.setColor(PlayerAppearance.color(this, R.attr.playerSelection));
        background.setCornerRadius(dp(8));
        row.setBackground(background);
        return row;
    }

    private LinearLayout historyRowDetails(LinearLayout row, Runnable action) {
        LinearLayout details = column();
        details.setGravity(Gravity.CENTER_VERTICAL);
        details.setMinimumHeight(dp(PlayerAppearance.MIN_TOUCH_DP));
        details.setPaddingRelative(dp(12), dp(8), dp(8), dp(8));
        row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
        if (action != null) {
            details.setBackground(PlayerHomeView.ripple(Color.TRANSPARENT, dp(8)));
            details.setFocusable(true);
            details.setOnClickListener(view -> action.run());
        }
        return details;
    }

    private TextView historyLine(LinearLayout parent, String label, boolean primary) {
        TextView line = new TextView(this);
        line.setText(label);
        line.setTextSize(settings.textSize(primary ? 15 : 13));
        line.setTextColor(PlayerAppearance.color(this,
                primary ? android.R.attr.textColorPrimary : android.R.attr.textColorSecondary));
        if (primary) {
            line.setTypeface(null, Typeface.BOLD);
            line.setSingleLine(true);
            line.setEllipsize(TextUtils.TruncateAt.END);
        }
        parent.addView(line, new LinearLayout.LayoutParams(-1, -2));
        return line;
    }

    private void historyStatus(LinearLayout details, String label, PlayerAppearance.StatusIcon icon) {
        TextView status = historyLine(details, label, false);
        status.setCompoundDrawablePadding(dp(4));
        icon.apply(status);
    }

    private void onVideoDownloadChanged() {
        if (!videoDownloads.isDownloading()) refreshVisibleStorage();
        updateHomeTask();
    }

    private void updateHomeTask() {
        if (destroyed || hasVideo || home == null) return;
        home.refreshRecentStatuses();
        boolean hasImprovement = work.taskHistory().isEmpty() && hasVisibleReviews();
        home.bindTaskHistory(work.taskHistory().isEmpty() && !hasImprovement ? null : this::showTaskHistory);
        if (session.runningTask != null) {
            scheduleTaskClock();
            boolean audio = session.runningTask == VideoSession.Task.TRANSCRIPT;
            int percent = audio ? session.backgroundProgress()
                    : TaskDetails.percent(session.taskDetailCompleted(), session.taskDetailTotal());
            String summary = audio ? session.audioProgressLabel() : session.taskDetailTotal() > 0
                    ? ui("task.sentences_progress", "progress", session.taskDetailCompleted() + "/" + session.taskDetailTotal())
                    : null;
            home.bindTask(ui(audio ? "transcript.create" : "models.offline"),
                    homeTaskName(session.videoUri(), session.videoName), TaskState.RUNNING,
                    TaskDetails.withModel(summary, session.runningModel()), percent, percent < 0 ? 0 : 100,
                    canResumeVideo(session.videoUri()) ? this::showRunningVideoTask : null, null, this::cancelVideoTask);
            home.setRemaining(displayFailure(session.remainingTaskTime()));
            return;
        }
        if (videoDownloads.isDownloading()) {
            int percent = videoDownloads.activePercent();
            home.bindTask(ui("player.download_video"), videoDownloads.activeTitle(), TaskState.RUNNING,
                    percent < 0 ? videoDownloads.activeLabel() : null, percent, percent < 0 ? 0 : 100,
                    videoDownloads::show, null, videoDownloads::cancel);
            return;
        }
        if (activeImprovement != null && activeImprovement.running()) {
            ImprovementReview review = activeImprovement;
            boolean scan = review.stage == ImprovementReview.Stage.SCAN;
            boolean generate = review.stage == ImprovementReview.Stage.GENERATE;
            home.bindTask(ui(review.titleKey()), review.name, TaskState.RUNNING,
                    review.stage == ImprovementReview.Stage.PREPARE ? null : improvementSummary(review),
                    scan ? review.checked : review.completed, scan ? review.total : generate ? review.batchSize : 0,
                    () -> showImprovementDetails(review), null, () -> finishImprovement(review, true));
            return;
        }
        VideoTaskCheckpoint interrupted = work.interruptedTask();
        if (interrupted != null) {
            String model = recoveryModelLabel(interrupted);
            String position = interrupted.audioPosition() > 0 ? TranscriptParser.formatTime(interrupted.audioPosition()) : null;
            String summary = TaskDetails.withModel(position, model);
            home.bindTask(ui(interrupted.target == null ? "transcript.create" : "models.offline"),
                    homeTaskName(interrupted.video, interrupted.name), TaskState.INTERRUPTED,
                    summary,
                    0, 0, () -> new PlayerAppearance.DialogBuilder(this, settings)
                            .setTitle(ui("task.details"))
                            .setMessage(homeTaskName(interrupted.video, interrupted.name) + "\n"
                                    + ui("task.background_interrupted") + "\n" + summary)
                            .setNegativeButton(ui("common.close"), null)
                            .setPositiveButton(ui("task.resume_background"), (dialog, which) -> resumeBackgroundTask(interrupted))
                            .show(), () -> resumeBackgroundTask(interrupted), () -> {
                        work.dismissInterruptedTask(interrupted);
                        updateHomeTask();
                    });
            return;
        }
        for (VideoWork.Result result : work.unreadResults()) {
            if (!canResumeVideo(result.video)) continue;
            TaskState state = result.failed ? TaskState.FAILED : result.stopped ? TaskState.STOPPED : TaskState.DONE;
            boolean retry = result.failed || result.stopped;
            String summary = !result.analysisOutcome.isEmpty() ? analysisOutcomeLabel(result.analysisOutcome)
                    : result.failed && !result.failureMessage.isEmpty() ? displayFailure(result.failureMessage)
                    : result.countLabel();
            home.bindTask(ui(result.task == VideoSession.Task.TRANSCRIPT ? "transcript.create" : "models.offline"),
                    homeTaskName(result.video, result.name), state, summary, 0, 0,
                    () -> showTaskDetails(result, ui("home.open"), () -> openTaskResult(result)),
                    () -> openTaskResult(result, retry, false), () -> {
                        work.markResultViewed(result);
                        updateHomeTask();
                    });
            home.taskMenu(anchor -> taskMenu(anchor, null, result, null,
                    () -> showTaskDetails(result, ui("home.open"), () -> openTaskResult(result))));
            return;
        }
        if (session.failedTask() != null && !hiddenFailure() && canResumeVideo(session.videoUri())
                && work.taskHistory().stream().noneMatch(result -> result.failed
                && result.task == session.failedTask() && result.video.equals(session.videoUri()))) {
            VideoSession.Task failed = session.failedTask();
            home.bindTask(ui(failed == VideoSession.Task.TRANSCRIPT ? "transcript.create" : "models.offline"),
                    homeTaskName(session.videoUri(), session.videoName), TaskState.FAILED,
                    displayFailure(session.failureMessage()), 0, 0, this::showTaskVideo,
                    () -> { showTaskVideo(); retryVideoTask(failed); }, null);
            return;
        }
        ImprovementReview review = savedImprovement(improvementReviews().getString("recent", null));
        if (review != null && reviewVisible(review) && canResumeVideo(Uri.parse(review.video))) {
            TaskState state = review.stage == ImprovementReview.Stage.FAILED ? TaskState.FAILED
                    : review.stage == ImprovementReview.Stage.REVIEW ? TaskState.DONE : TaskState.STOPPED;
            home.bindTask(ui(review.titleKey()), review.name, state,
                    state == TaskState.FAILED && !TextUtils.isEmpty(review.error) ? displayFailure(review.error)
                            : state == TaskState.DONE ? improvementSummary(review) : improvementCounts(review),
                    0, 0, () -> showImprovementDetails(review),
                    () -> openImprovementVideo(review, state != TaskState.DONE), () -> {
                        improvementReviews().edit().remove("recent").putBoolean("dismissed_recent", true).apply();
                        updateHomeTask();
                    });
            home.taskMenu(anchor -> taskMenu(anchor, null, null, review, () -> showImprovementDetails(review)));
            return;
        }
        home.bindTask(null, null, null, null, 0, 0, null, null, null);
    }


    private VideoWork.Result dismissedFailure;

    private boolean hiddenFailure() {
        return dismissedFailure != null && dismissedFailure.video.equals(session.videoUri())
                && dismissedFailure.task == session.failedTask();
    }

    private boolean reviewVisible(ImprovementReview review) {
        return review.running() || review.stage == ImprovementReview.Stage.REVIEW ||
                improvementReviews().getLong("hidden:" + improvementKey(review), -1) != review.updatedAt;
    }

    private Boolean hasReviews;

    private boolean hasVisibleReviews() {
        if (hasReviews == null) hasReviews = !visibleReviews().isEmpty();
        return hasReviews;
    }

    private List<ImprovementReview> visibleReviews() {
        List<ImprovementReview> reviews = new ArrayList<>();
        for (String key : improvementReviews().getAll().keySet()) {
            if (!key.startsWith("source:") && !key.startsWith("translation:")) continue;
            ImprovementReview review = savedImprovement(key);
            if (review != null && reviewVisible(review)) reviews.add(review);
        }
        return reviews;
    }

    private boolean removable(ImprovementReview review) {
        return review.stage == ImprovementReview.Stage.FAILED || review.stage == ImprovementReview.Stage.STOPPED;
    }

    private final class TaskSelection {
        final List<VideoWork.Result> results = new ArrayList<>();
        final List<ImprovementReview> reviews = new ArrayList<>();

        TaskSelection() {}

        TaskSelection(long since) {
            for (VideoWork.Result result : work.taskHistory())
                if (result.finishedAt >= since) results.add(result);
            for (ImprovementReview review : visibleReviews())
                if (removable(review) && review.updatedAt >= since) reviews.add(review);
        }

        int size() { return results.size() + reviews.size(); }

        void clear() {
            hasReviews = null;
            work.removeHistory(results);
            android.content.SharedPreferences.Editor editor = improvementReviews().edit();
            for (VideoWork.Result result : results)
                if (result.failed && result.video.equals(session.videoUri()) && result.task == session.failedTask())
                    dismissedFailure = result;
            for (ImprovementReview review : reviews)
                if (removable(review)) editor.putLong("hidden:" + improvementKey(review), review.updatedAt);
            editor.apply();
            updateHomeTask();
        }
    }

    private void confirmTasks(Runnable delete) {
        new PlayerAppearance.DialogBuilder(this, settings).setTitle(ui("task.clear_history"))
                .setMessage(ui("task.clear_note")).setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.delete"), (d, w) -> delete.run()).show();
    }

    private void taskMenu(View anchor, AlertDialog dialog, VideoWork.Result result,
                          ImprovementReview review, Runnable details) {
        PlayerPopupMenu menu = new PlayerPopupMenu(anchor, settings);
        menu.add(ui("task.details")).setOnMenuItemClickListener(item -> { details.run(); return true; });
        boolean stopped = result != null ? result.stopped : review.stage == ImprovementReview.Stage.STOPPED;
        boolean failed = result != null ? result.failed : review.stage == ImprovementReview.Stage.FAILED;
        if ((stopped || failed) && session.runningTask == null && !videoDownloads.isDownloading()
                && canResumeVideo(result != null ? result.video : Uri.parse(review.video))) {
            menu.add(ui(failed ? "common.retry" : "task.resume_background")).setOnMenuItemClickListener(item -> {
                if (dialog != null) dialog.dismiss();
                if (result != null) openTaskResult(result, true, false);
                else openImprovementVideo(review, true);
                return true;
            });
        }
        if (dialog == null) {
            menu.add(ui("common.close")).setOnMenuItemClickListener(item -> {
                if (result != null) work.markResultViewed(result);
                else improvementReviews().edit().remove("recent").putBoolean("dismissed_recent", true).apply();
                updateHomeTask();
                return true;
            });
        }
        if (result != null || removable(review)) {
            menu.add(1, PlayerAppearance.dangerLabel(this, ui("home.remove_history"))).setOnMenuItemClickListener(item -> {
                if (dialog != null) dialog.dismiss();
                TaskSelection selection = new TaskSelection();
                if (result != null) selection.results.add(result);
                else selection.reviews.add(review);
                if (dialog == taskDialog) taskDialog = null;
                selection.clear();
                if (dialog != null) showTaskHistory();
                showTaskUndo(() -> {
                    hasReviews = null;
                    if (result != null) {
                        if (dismissedFailure == result) dismissedFailure = null;
                        work.restoreHistory(result);
                    }
                    else improvementReviews().edit().remove("hidden:" + improvementKey(review)).apply();
                    updateHomeTask();
                    if (dialog != null && taskDialog != null && taskDialog.isShowing()) {
                        taskDialog.dismiss();
                        showTaskHistory();
                    } else if (dialog != null && !hasVideo) showTaskHistory();
                });
                return true;
            });
        }
        menu.show();
    }

    private AlertDialog taskDialog;
    private android.widget.PopupWindow undoPopup;

    private void showTaskUndo(Runnable undo) {
        if (undoPopup != null) undoPopup.dismiss();
        Button button = new Button(this);
        button.setText(ui("task.undo_message", "message", ui("task.removed"), "action", ui("transcript.undo")));
        android.widget.PopupWindow popup = new android.widget.PopupWindow(button, -2, -2);
        undoPopup = popup;
        button.setOnClickListener(v -> { popup.dismiss(); undo.run(); });
        android.view.Window window = taskDialog != null && taskDialog.isShowing() ? taskDialog.getWindow() : null;
        View root = (window != null ? window : getWindow()).getDecorView();
        popup.setOnDismissListener(() -> { if (undoPopup == popup) undoPopup = null; });
        popup.showAtLocation(root, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, dp(48));
        main.postDelayed(popup::dismiss, 6000);
    }

    private void showTaskHistory() {
        LinearLayout list = form();
        AlertDialog dialog = historyDialog("home.task_history", list);
        List<HistoryRow> rows = new ArrayList<>();
        for (ImprovementReview review : visibleReviews()) {
            LinearLayout row = historyRow();
            LinearLayout details = historyRowDetails(row, () -> {
                dialog.dismiss();
                showImprovementDetails(review);
            });
            historyLine(details, ui(review.titleKey()), true);
            historyFilename(details, homeTaskName(Uri.parse(review.video), review.name));
            PlayerAppearance.StatusIcon icon;
            switch (review.stage) {
                case FAILED:
                    icon = PlayerAppearance.StatusIcon.ERROR;
                    break;
                case STOPPED:
                    icon = PlayerAppearance.StatusIcon.WARNING;
                    break;
                case REVIEW:
                    icon = PlayerAppearance.StatusIcon.SUCCESS;
                    break;
                default:
                    icon = PlayerAppearance.StatusIcon.WORKING;
            }
            historyStatus(details, historyStateAndTime(improvementSummary(review), review.updatedAt), icon);
            iconButton(row, R.drawable.ic_control_more, ui("common.options"), false, null)
                    .setOnClickListener(anchor -> taskMenu(anchor, dialog, null, review, details::performClick));
            rows.add(new HistoryRow(row, review.updatedAt));
        }
        for (VideoWork.Result result : work.taskHistory()) {
            String task = ui(result.task == VideoSession.Task.TRANSLATION
                    ? "transcript.translate_transcript" : "transcript.create");
            String state = result.failed ? ui("task.failed")
                    : ui(result.stopped ? "task.history_cancelled" : "task.completed");
            if (!result.analysisOutcome.isEmpty()) state = analysisOutcomeLabel(result.analysisOutcome);
            LinearLayout row = historyRow();
            LinearLayout details = historyRowDetails(row, () -> {
                dialog.dismiss();
                work.markResultViewed(result);
                updateHomeTask();
                boolean available = canResumeVideo(result.video);
                showTaskDetails(result, available ? ui("home.open") : null,
                        available ? () -> openTaskResult(result) : null);
            });
            LinearLayout heading = row(details);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            TextView taskName = historyLine(heading, task, true);
            taskName.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (!result.viewed) {
                TextView badge = historyLine(heading, ui("task.history_new"), false);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
                params.setMarginStart(dp(8));
                badge.setLayoutParams(params);
                badge.setTextColor(PlayerAppearance.color(this, R.attr.playerButtonAccentInk));
            }
            historyFilename(details, homeTaskName(result.video, result.name));
            PlayerAppearance.StatusIcon icon = result.failed ? PlayerAppearance.StatusIcon.ERROR
                    : result.stopped ? PlayerAppearance.StatusIcon.WARNING : PlayerAppearance.StatusIcon.SUCCESS;
            historyStatus(details, historyStateAndTime(state, result.finishedAt), icon);
            iconButton(row, R.drawable.ic_control_more, ui("common.options"), false, null)
                    .setOnClickListener(anchor -> taskMenu(anchor, dialog, result, null, details::performClick));
            rows.add(new HistoryRow(row, result.finishedAt));
        }
        if (rows.isEmpty()) return;
        rows.sort((first, second) -> Long.compare(second.timestamp, first.timestamp));
        for (HistoryRow entry : rows) list.addView(entry.view);
        taskDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (taskDialog == dialog) {
                taskDialog = null;
                if (undoPopup != null) undoPopup.dismiss();
            }
        });
        showSheet(dialog);
    }

    private void historyFilename(LinearLayout details, String filename) {
        TextView name = historyLine(details, filename, false);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
    }

    private String historyStateAndTime(String state, long timestamp) {
        return timestamp > 0 ? state + " · " + ModelTaskTiming.formatTime(timestamp) : state;
    }

    private static final class HistoryRow {
        final View view;
        final long timestamp;

        HistoryRow(View view, long timestamp) {
            this.view = view;
            this.timestamp = timestamp;
        }
    }

    private void cancelVideoTask() {
        if (session.busy) work.cancelWork(UiText.brief(UiText.label("task.stopped")));
    }

    private String homeTaskName(Uri video, String name) {
        return TextUtils.isEmpty(name) ? PlaybackSessionStore.fallbackName(video) : name;
    }

    private void showRunningVideoTask() {
        if (session.runningTask == null || !canResumeVideo(session.videoUri())) {
            updateHomeTask();
            return;
        }
        showTaskDetails(null, ui("home.open"), () -> {
            ++openRequest;
            showTaskVideo();
        });
    }

    private String recoveryModelLabel(VideoTaskCheckpoint task) {
        if (task.target != null) {
            M2mModelStore model = task.translationModel(work.models);
            return model == null ? ui("common.auto") : model.name;
        }
        if (TextUtils.isEmpty(task.model) || ModelPreferences.isLegacySpeech(task.model)) return ui("common.auto");
        return "Vosk · " + defaultLabel(task.model);
    }

    private void resumeBackgroundTask(VideoTaskCheckpoint task) {
        if (work.interruptedTask() != task || videoDownloads.isDownloading()) return;
        if (!canResumeVideo(task.video)) {
            showStatus(ui("player.video_unavailable"));
            return;
        }
        int request = ++openRequest;
        savePlaybackSession();
        sessionStore.load(task.video, restored -> {
            if (destroyed || !started || request != openRequest || work.interruptedTask() != task
                    || videoDownloads.isDownloading() || task.video.equals(work.transcriptMutation())) return;
            if (restored == null || !task.identity.equals(restored.identity)
                    || (task.target != null && restored.cues.isEmpty())) {
                showStatus(ui("task.saved_result_unavailable"));
                return;
            }
            if (!task.modelAvailable(work.models)) {
                ModelTab tab = task.target == null ? ModelTab.RECOGNITION : ModelTab.TRANSLATION;
                new PlayerAppearance.DialogBuilder(this, settings)
                        .setTitle(ui("task.resume_background"))
                        .setMessage(ui("task.resume_model_required", "model", recoveryModelLabel(task)))
                        .setNegativeButton(ui("common.close"), null)
                        .setPositiveButton(ui("models.manage"), (dialog, which) -> showModels(tab, null))
                        .show();
                return;
            }
            openVideo(task.video, restored);
            session.resumeTask(task);
            updateControls(work.status());
        });
    }

    private void showTaskVideo() {
        hasVideo = true;
        title.setText(TextUtils.isEmpty(session.videoName) ? "Video" : session.videoName);
        updateControls(work.status());
        playerView.showController();
        sync();
    }

    private void openTaskResult(VideoWork.Result result) {
        openTaskResult(result, false, false);
    }

    private void openTaskResult(VideoWork.Result result, boolean retry, boolean play) {
        if (!work.taskHistory().contains(result) || videoDownloads.isDownloading() || session.runningTask != null) return;
        if (!canResumeVideo(result.video)) {
            work.markResultViewed(result);
            updateHomeTask();
            showStatus(ui("player.video_unavailable"));
            return;
        }
        if (retry && result.video.equals(currentVideo) && result.video.equals(session.videoUri())
                && java.util.Objects.equals(result.identity, currentVideoIdentity)) {
            ++openRequest;
            work.markResultViewed(result);
            showTaskVideo();
            retryVideoTask(result.task);
            return;
        }
        int request = ++openRequest;
        savePlaybackSession();
        sessionStore.load(result.video, restored -> {
            if (destroyed || request != openRequest
                    || videoDownloads.isDownloading() || session.runningTask != null
                    || result.video.equals(work.transcriptMutation())) return;
            if (restored == null || restored.identity == null || (!result.stopped && !result.failed && restored.cues.isEmpty())
                    || (result.identity != null && !result.identity.equals(restored.identity))
                    || !canResumeVideo(result.video)) {
                work.markResultViewed(result);
                updateHomeTask();
                showStatus(ui("task.saved_result_unavailable"));
                return;
            }
            if (result.video.equals(currentVideo) && restored.identity.equals(currentVideoIdentity)) {
                showTaskVideo();
            } else {
                openVideo(result.video, restored);
            }
            if (play) {
                work.markResultViewed(result);
                requestPlayback();
            } else if (result.stopped || result.failed) {
                work.markResultViewed(result);
                if (retry) retryVideoTask(result.task);
            } else {
                showResultPanel(result);
            }
        });
    }

    private void retryVideoTask(VideoSession.Task task) {
        if (task == VideoSession.Task.TRANSLATION) showTranslationOptions(false);
        else if (!session.audioTracksScanned) recognitionRetryRequest = openRequest;
        else if (!session.tracks.isEmpty()) chooseTrack();
        else showStatus(ui("player.no_audio_track"));
    }

    private void showResultPanel(VideoWork.Result result) {
        boolean translation = result.task == VideoSession.Task.TRANSLATION;
        if (session.cues.isEmpty() || (translation && session.targetLanguage == null)) {
            work.markResultViewed(result);
            showStatus(ui("task.saved_result_unavailable"));
            return;
        }
        showCueTranscript();
        work.markResultViewed(result);
    }

    void showCueTranscript() {
        if (fullscreen) setFullscreen(false);
        setTranscriptVisible(true);
        refreshTranscript();
        resumeFollowing();
    }

    private void resumeRecentVideo(Uri uri) {
        int requestId = ++openRequest;
        if (!canResumeVideo(uri)) {
            sessionStore.removeRecent(uri);
            updateResumeVideo();
            showStatus(ui("player.video_unavailable"));
            return;
        }
        if (uri.equals(currentVideo)) {
            work.playbackHistoryCleared = false;
            if (work.pendingRecentGrantFlags < 0 && player.getPlayerError() == null) {
                sessionStore.recordOpened(uri, session.videoName);
            }
            hasVideo = true;
            title.setText(session.videoName);
            updateControls(work.status());
            playerView.showController();
            sync();
            if (PlaybackSessionStore.isAtEnd(playbackHistoryPosition(), player.getDuration())) {
                playbackController.seekTo(0);
            }
            requestPlayback();
            return;
        }
        pausePlayback();
        savePlaybackSession();
        sessionStore.loadRecent(uri, restored -> {
            if (destroyed || requestId != openRequest) return;
            long position = restored == null ? 0 : restored.position;
            if (restored != null && PlaybackSessionStore.isAtEnd(position, restored.duration)) {
                position = 0;
            }
            openVideo(uri, restored, true, 0, position);
            requestPlayback();
        });
    }

    private void openSavedVideo(File file) {
        openSavedVideo(file, -1);
    }

    void playWebVideo(WebVideoFinder.Candidate source, long initialPosition,
                      java.util.function.LongConsumer findAgain, Runnable openPage, Runnable download) {
        if (webVideoPlayer != null) webVideoPlayer.dismiss();
        pausePlayback();
        var dataSources = new androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(PublicVideoHttp.streamClient());
        StreamingCaptions captions = newStreamingCaptions();
        var sources = new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSources);
        MediaItem item = new MediaItem.Builder().setUri(source.url.toExternalForm())
                .setMimeType(source.mime()).build();
        ExoPlayer stream = new ExoPlayer.Builder(this, new StreamingPcmRenderers(this, captions)).build();
        TextView error = new TextView(this);
        LinearLayout content = WebVideoDialogLayout.body(this);
        AlertDialog dialog = new PlayerAppearance.DialogBuilder(this, settings)
                .setView(WebVideoDialogLayout.scroll(content)).create();
        android.app.Dialog expanded = new android.app.Dialog(this,
                android.R.style.Theme_Material_NoActionBar_Fullscreen);
        FrameLayout fullscreenHost = new FrameLayout(this);
        expanded.setContentView(fullscreenHost);
        OnlinePlayerView view = new OnlinePlayerView(this, stream, captions, settings,
                () -> {
                    if (expanded.isShowing()) expanded.dismiss();
                    else dialog.dismiss();
                }, playerView -> {
                    if (expanded.isShowing()) expanded.dismiss();
                    else expandOnlinePlayer(expanded, fullscreenHost, playerView);
                });
        captions.attach(stream, view.video);
        int playerHeight = Math.max(244, Math.min(400, getResources().getConfiguration().screenHeightDp - 120));
        LinearLayout recovery = WebVideoDialogLayout.column(this);
        recovery.setVisibility(View.GONE);
        var openOnPage = WebVideoDialogLayout.button(this, settings, ui("player.play_on_page"), true, () -> {
            dialog.dismiss();
            if (openPage != null) openPage.run();
        });
        openOnPage.setVisibility(openPage == null ? View.GONE : View.VISIBLE);
        Runnable retrySource = () -> {
            long position = stream.getCurrentPosition();
            expanded.dismiss();
            dialog.dismiss();
            findAgain.accept(position);
        };
        android.app.Dialog[] qualityDialog = new android.app.Dialog[1];
        content.addView(view, new LinearLayout.LayoutParams(-1, WebVideoDialogLayout.dp(this, playerHeight)));
        WebVideoDialogLayout.add(content, captions.controls(), 8);
        WebVideoDialogLayout.add(recovery, error, 0);
        WebVideoDialogLayout.add(recovery, openOnPage, 8);
        if (download != null) {
            var save = WebVideoDialogLayout.button(this, settings, ui("player.download_video"), false, () -> {
                dialog.dismiss();
                download.run();
            });
            WebVideoDialogLayout.add(recovery, save, 8);
        }
        WebVideoDialogLayout.add(content, recovery, 8);
        if (download != null) {
            view.action("player.download_video", () -> {
                dialog.dismiss();
                download.run();
            });
        }
        view.action("export.title", () -> showOnlineVideoExport(stream, captions,
                (cancelled, ready, failure, cleanup) -> ready.accept(sources.createMediaSource(item))));
        view.sourceInfo(source.url.getHost(), ui("file_info.online"), source.url.getHost() + " · " + source.format);
        stream.addListener(new Player.Listener() {
            @Override public void onTracksChanged(@NonNull Tracks tracks) {
                int available = 0;
                for (Tracks.Group group : tracks.getGroups()) {
                    if (group.getType() != C.TRACK_TYPE_VIDEO) continue;
                    for (int index = 0; index < group.length; index++) {
                        if (group.isTrackSupported(index)) available++;
                    }
                }
                view.action("player.quality", available > 1 ? () -> {
                    qualityDialog[0] = new androidx.media3.ui.TrackSelectionDialogBuilder(
                            MainActivity.this, ui("player.quality"), stream, C.TRACK_TYPE_VIDEO).build();
                    qualityDialog[0].show();
                } : null);
            }

            @Override public void onPlayerError(@NonNull PlaybackException failure) {
                view.failed(webPlaybackError(failure), retrySource);
                error.setText(openPage == null ? "" : ui("player.stream_page_session"));
                error.setVisibility(openPage == null ? View.GONE : View.VISIBLE);
                recovery.setVisibility(View.VISIBLE);
            }
        });
        dialog.setOnDismissListener(ignored -> {
            expanded.dismiss();
            if (qualityDialog[0] != null) qualityDialog[0].dismiss();
            captions.close();
            view.release();
            stream.release();
            if (webVideoPlayer == dialog) {
                webVideoPlayer = null;
                webVideoCaptions = null;
            }
        });
        webVideoPlayer = dialog;
        webVideoCaptions = captions;
        PlayerAppearance.showDialog(dialog, settings);
        captions.start(() -> sources.createMediaSource(item), initialPosition, true, stream::play);
    }

    private void expandOnlinePlayer(android.app.Dialog dialog, FrameLayout host, OnlinePlayerView view) {
        Runnable restore = view.moveTo(host);
        dialog.setOnDismissListener(ignored -> restore.run());
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window == null) return;
        window.setLayout(-1, -1);
        WindowInsetsControllerCompat controls = WindowCompat.getInsetsController(window, host);
        controls.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controls.hide(WindowInsetsCompat.Type.systemBars());
    }

    void showOnlineVideoExport(ExoPlayer player, StreamingCaptions captions, OnlineVideoExport.AcquireSource source) {
        if (onlineVideoExport == null) onlineVideoExport = new OnlineVideoExport(this, settings);
        onlineVideoExport.show(player, captions, source);
    }

    void chooseOnlineExportDocument(Intent intent) {
        onlineVideoExporter.launch(intent);
    }

    StreamingCaptions newStreamingCaptions() {
        return new StreamingCaptions(this, settings, session.generator, work.models);
    }

    private String webPlaybackError(PlaybackException failure) {
        for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof PublicVideoHttp.RangeUnsupportedException) {
                return ui("player.stream_range_unsupported");
            }
            if (cause instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                int status = ((androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) cause).responseCode;
                return ui("player.stream_http", "status", Integer.toString(status)) + "\n"
                        + displayFailure(VideoUrlPolicy.downloadHttpError(status));
            }
        }
        return ui("player.stream_failed", "code", failure.getErrorCodeName());
    }

    void saveTelegramForPlayback(VideoSourceResolver.Source source,
                                 java.util.function.BiConsumer<File, String> completion) {
        videoDownloads.saveTelegramForPlayback(source, completion);
    }

    void openSavedVideo(File file, long position) {
        Uri uri = Uri.fromFile(file);
        int requestId = ++openRequest;
        pausePlayback();
        savePlaybackSession();
        sessionStore.load(uri, restored -> {
            if (destroyed || requestId != openRequest) return;
            openVideo(uri, restored);
            if (position >= 0 && uri.equals(currentVideo) && !uri.equals(work.transcriptMutation())) {
                playbackController.seekTo(position);
            }
        });
    }

    private void openPicker() {
        pick(videoPicker, "video/*");
    }

    private void setFullscreen(boolean enabled) {
        fullscreen = enabled;
        playerView.setFullscreenButtonState(enabled);
        updatePlaybackBackground();
        fitPortraitVideo();
        playerView.setControllerHideOnTouch(!keepsPlaybackBarVisible());
        applySystemBars();
        updateControls(null);
        showPlaybackControls();
    }

    private void updatePlaybackBackground() {
        boolean useLightBackground = lightTheme && !fullscreen;
        int color = useLightBackground ? 0xFFF1F4F8 : Color.BLACK;
        playerView.setBackgroundColor(color);
        playerView.setShutterBackgroundColor(color);
        if (playbackBottomScrim != null) {
            playbackBottomScrim.setVisibility(useLightBackground ? View.VISIBLE : View.GONE);
            updatePlaybackScrimBounds();
        }
    }

    private void updatePlaybackScrimBounds() {
        if (fullscreen) {
            playbackControlsScrim.setClipBounds(null);
            return;
        }
        View contentFrame = playerView.findViewById(androidx.media3.ui.R.id.exo_content_frame);
        Rect bounds = new Rect(0, 0, contentFrame.getWidth(), contentFrame.getHeight());
        playerView.offsetDescendantRectToMyCoords(contentFrame, bounds);
        playerView.offsetRectIntoDescendantCoords(playbackControlsScrim, bounds);
        playbackControlsScrim.setClipBounds(bounds);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration configuration) {
        super.onConfigurationChanged(configuration);
        orientation = configuration.orientation;
        if (isLightTheme(settings.colorMode) != lightTheme) {
            refreshAppearance();
        } else {
            updatePlaybackLayout();
            if (appearanceDraft != null && appearanceDraft.colorMode == 2) {
                updateAppearancePreview(appearancePreview, appearanceDraft);
            }
        }
        updateChromeVisibility();
    }

    LinearLayout row(LinearLayout panel) {
        LinearLayout row = new LinearLayout(this);
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    Button button(LinearLayout row, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(dp(48)); // Maintain an accessible touch target.
        button.setMinimumHeight(dp(48));
        PlayerAppearance.styleButton(button, false, settings);
        button.setPadding(dp(8), dp(4), dp(8), dp(4));
        button.setOnClickListener(view -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        PlayerAppearance.spaceControls(row);
        row.addView(button, params);
        return button;
    }

    private boolean handlePlayerBack() {
        if (work.transcriptMutation() != null) return true;
        if (settingsScreen != null) {
            if (settingsDetail) leaveSettingsDetail();
            else closeSettings();
        } else if (fullscreen) {
            setFullscreen(false);
        } else if (transcriptPanel.isShown()) {
            setTranscriptVisible(false);
        } else if (hasVideo) {
            ++openRequest;
            sessionStore.cancelLoad();
            pausePlayback();
            savePlaybackSession();
            hasVideo = false;
            captionBufferNoticeRow.setVisibility(View.GONE);
            subtitle.setText("");
            subtitle.setVisibility(View.GONE);
            if (getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            }
            title.setText(R.string.app_name);
            updateResumeVideo();
            updateControls("");
        } else {
            return false;
        }
        return true;
    }

    private ActivityResultLauncher<Intent> documentLauncher(DocumentRequest request) {
        return getActivityResultRegistry().register("document:" + request.name(), this,
                new ActivityResultContracts.StartActivityForResult(),
                result -> onDocumentResult(request, result));
    }

    private void pick(ActivityResultLauncher<Intent> launcher, String type) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(type);
        launcher.launch(intent);
    }

    private ModelExport modelExport(String model) throws java.io.IOException {
        WhisperModel detector = WhisperModel.from(model);
        if (detector != null) return detector.export(this);
        if (ModelPreferences.GEMMA_IT.equals(model)) return work.models.gemmaIt.exportModel();
        if ("qwen-light".equals(model)) return work.models.contextModel(true).exportModel();
        if ("qwen".equals(model)) return work.models.contextModel(false).exportModel();
        M2mModelStore translation = work.models.translationModel(model);
        if (translation != null) return translation.exportModel();
        return work.models.vosk.exportModel(model);
    }

    private void pickModelExport(String model) {
        if (session.busy || work.models.pending()) return;
        try {
            ModelExport export = modelExport(model);
            pendingModelExport = model;
            modelExporter.launch(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(export.mimeType).putExtra(Intent.EXTRA_TITLE, export.name));
        } catch (java.io.IOException | android.content.ActivityNotFoundException error) {
            pendingModelExport = null;
            storageMessage(ui("models.export_picker_failed"));
        }
    }

    private void writeModelExport(String model, Uri destination) {
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        AlertDialog progress = new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("models.export")).setMessage(ui("models.export_preparing"))
                .setCancelable(false).setPositiveButton(ui("common.stop"), null).create();
        showSheet(progress);
        Button stop = progress.getButton(AlertDialog.BUTTON_POSITIVE);
        PlayerAppearance.styleDialogTaskCancel(stop);
        stop.setOnClickListener(view -> {
            cancelled.set(true);
            stop.setEnabled(false);
            progress.setMessage(ui("models.export_stopping"));
        });
        storageIo.execute(() -> {
            String message;
            try {
                if (session.busy || work.models.pending()) throw new java.io.IOException("Model đang được sử dụng.");
                ModelExport export = modelExport(model);
                long total = export.bytes();
                try (java.io.OutputStream output = getContentResolver().openOutputStream(destination, "wt")) {
                    if (output == null) throw new java.io.IOException("Không mở được tệp đích.");
                    export.write(output, cancelled::get, written -> main.post(() -> {
                        if (progress.isShowing() && !cancelled.get()) {
                            progress.setMessage(storageSize(written) + " / " + storageSize(total));
                        }
                    }));
                }
                if (cancelled.get()) throw new java.io.InterruptedIOException();
                message = ui("models.export_done", "model", export.name);
            } catch (java.io.IOException | RuntimeException error) {
                try {
                    android.provider.DocumentsContract.deleteDocument(getContentResolver(), destination);
                } catch (Exception ignored) {
                    // Some document providers do not support deleting an incomplete export.
                }
                message = cancelled.get() ? ui("models.export_cancelled") : ui("models.export_failed");
            }
            String result = message;
            main.post(() -> {
                if (destroyed) return;
                progress.dismiss();
                storageMessage(result);
            });
        });
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("pendingTranscriptExport", pendingTranscriptExport);
        state.putString("pendingVoskImport", pendingVoskImport);
        state.putString("pendingWhisperImport", pendingWhisperImport);
        state.putString("pendingModelExport", pendingModelExport);
        state.putString("pendingInterfaceLanguageExport", pendingInterfaceLanguageExport);
        if (telegramContent != null) state.putBundle("telegramContent", telegramContent.saveState());
    }

    private void onDocumentResult(DocumentRequest request, ActivityResult activityResult) {
        int result = activityResult.getResultCode();
        Intent data = activityResult.getData();
        if (request == DocumentRequest.EXPORT_ONLINE_VIDEO) {
            if (onlineVideoExport != null) onlineVideoExport.documentResult(
                    result == RESULT_OK && data != null ? data.getData() : null);
            return;
        }
        if (request == DocumentRequest.IMPORT_INTERFACE_LANGUAGE) {
            if (result == RESULT_OK && data != null && data.getData() != null) importInterfaceLanguage(data.getData());
            return;
        }
        if (request == DocumentRequest.EXPORT_INTERFACE_LANGUAGE) {
            InterfaceLanguages.Pack pack = interfaceLanguages.get(pendingInterfaceLanguageExport);
            pendingInterfaceLanguageExport = null;
            if (pack != null && result == RESULT_OK && data != null && data.getData() != null) {
                exportInterfaceLanguage(pack, data.getData());
            }
            return;
        }
        if (request == DocumentRequest.EXPORT_MODEL) {
            String model = pendingModelExport;
            pendingModelExport = null;
            if (model != null && result == RESULT_OK && data != null && data.getData() != null) {
                writeModelExport(model, data.getData());
            }
            return;
        }
        if (request == DocumentRequest.IMPORT_WHISPER) {
            WhisperModel model = WhisperModel.from(pendingWhisperImport);
            pendingWhisperImport = null;
            if (model != null && result == RESULT_OK && data != null && data.getData() != null) {
                installWhisper(model, data.getData());
            }
            return;
        }
        if (request == DocumentRequest.IMPORT_VOSK_MODEL) {
            String language = pendingVoskImport;
            pendingVoskImport = null;
            if (language != null && result == RESULT_OK && data != null && data.getData() != null && !session.busy) {
                if ("added".equals(language)) inspectAddedVoskArchive(data.getData());
                else importVoskArchive(language, data.getData());
            }
            return;
        }
        if (request == DocumentRequest.IMPORT_GEMMA_IT || request == DocumentRequest.IMPORT_QWEN_LIGHT || request == DocumentRequest.IMPORT_QWEN) {
            if (result == RESULT_OK && data != null && data.getData() != null && !session.busy) {
                OfflineModels models = work.models;
                models.importContextModel(request == DocumentRequest.IMPORT_GEMMA_IT ? models.gemmaIt : models.contextModel(request == DocumentRequest.IMPORT_QWEN_LIGHT),
                        getContentResolver(), data.getData());
            }
            return;
        }
        if (request == DocumentRequest.IMPORT_M2M_MODEL || request == DocumentRequest.IMPORT_M2M_LARGE_MODEL
                || request == DocumentRequest.IMPORT_TRANSLATE_GEMMA || request == DocumentRequest.IMPORT_HY_MT) {
            M2mModelStore model = request == DocumentRequest.IMPORT_TRANSLATE_GEMMA ? work.models.gemma
                    : request == DocumentRequest.IMPORT_HY_MT ? work.models.hy
                    : request == DocumentRequest.IMPORT_M2M_LARGE_MODEL ? work.models.m2mLarge : work.models.m2m;
            if (result != RESULT_OK || data == null || session.busy) {
                if (!work.models.m2mInstall(model).active) work.models.m2mInstall(model).publish();
                return;
            }
            List<Uri> files = new ArrayList<>();
            android.content.ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri uri = clip.getItemAt(i).getUri();
                    if (uri != null) files.add(uri);
                }
            } else if (data.getData() != null) {
                files.add(data.getData());
            }
            if (files.isEmpty() && !work.models.m2mInstall(model).active) work.models.m2mInstall(model).publish();
            work.models.importM2mFiles(model, getContentResolver(), files);
            return;
        }
        if (request == DocumentRequest.EXPORT_TRANSCRIPT) {
            finishTranscriptExport(result == RESULT_OK && data != null ? data.getData() : null);
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == DocumentRequest.OPEN_VIDEO) {
            int requestId = ++openRequest;
            pausePlayback();
            savePlaybackSession();
            sessionStore.load(uri, restored -> {
                if (destroyed || requestId != openRequest) return;
                savePlaybackSession();
                openVideo(uri, restored, true, data.getFlags());
            });
        } else if (request == DocumentRequest.IMPORT_MANUAL_TRANSLATION) {
            showManualTranslationInput(uri);
        } else if (request == DocumentRequest.OPEN_SUBTITLES && hasVideo) {
            LinearLayout form = form();
            List<String> codes = targetLanguages();
            Spinner source = languages(form, ui("settings.subtitle_language"), codes, settings.sourceLanguage);
            showSheet(sheet(ui("player.import_srt_vtt"), form).setNegativeButton(ui("common.cancel"), null)
                    .setPositiveButton(ui("common.import"), (dialog, which) ->
                            session.load(uri, codes.get(source.getSelectedItemPosition()))));
        }
    }

    private boolean hasPersistedRead(Uri uri) {
        return getContentResolver().getPersistedUriPermissions().stream()
                .anyMatch(permission -> uri.equals(permission.getUri()) && permission.isReadPermission());
    }

    private void persistReadPermission(Uri uri, int flags) {
        if ((flags & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // Providers may grant read access only for the current session.
            }
        }
    }

    private void openVideo(Uri uri, PlaybackSessionStore.Snapshot restored) {
        openVideo(uri, restored, true, 0);
    }

    private void openVideo(Uri uri, PlaybackSessionStore.Snapshot restored, boolean resetSession,
                           int grantFlags) {
        openVideo(uri, restored, resetSession, grantFlags, restored == null ? 0 : restored.position);
    }

    private void openVideo(Uri uri, PlaybackSessionStore.Snapshot restored, boolean resetSession,
                           int grantFlags, long position) {
        if (uri.equals(work.transcriptMutation())) return;
        skippedSubtitleMode = false;
        skippedSpeechMode = false;
        cancelDecoderRetry();
        decoderRetryUsed = false;
        if (ui(DECODER_RECLAIMED_KEY).contentEquals(status.getText())) showStatus("");
        waitingForCaptionBuffer = false;
        wholeVideoBufferCancelled = false;
        bufferedSpeech.reset();
        speech.stop();
        hasVideo = true;
        savedTranscriptVersion = -1;
        activeRow = -1;
        selectedTranscriptRow = -1;
        setTranscriptVisible(false);
        languageProbe.reset();
        currentVideo = uri;
        currentVideoIdentity = restored == null ? null : restored.identity;
        currentDurationRevision = restored == null ? null : restored.durationRevision;
        skippedTranslationVersion = -1;
        player.setPlayWhenReady(false);
        player.setMediaItem(MediaItem.fromUri(uri), position);
        if (resetSession) {
            work.playbackHistoryCleared = false;
            session.open(uri, settings.sourceLanguage, restored);
            work.pendingRecentGrantFlags = grantFlags & Intent.FLAG_GRANT_READ_URI_PERMISSION;
        }
        title.setText(TextUtils.isEmpty(session.videoName) ? "Video" : session.videoName);
        player.prepare();
        updateControls(null);
        playerView.showController();
        sync();
    }

    private void recoverReclaimedDecoder(PlaybackException error) {
        showStatus(ui(DECODER_RECLAIMED_KEY));
        if (!started || !hasVideo || currentVideo == null || decoderRetryUsed || decoderRetry != null) return;

        int request = openRequest;
        decoderRetry = () -> {
            decoderRetry = null;
            if (!started || !hasVideo || request != openRequest || player.getPlayerError() != error) return;

            decoderRetryUsed = true;
            // prepare() retries the current item at its existing position and playWhenReady state.
            player.prepare();
        };
        main.postDelayed(decoderRetry, DECODER_RETRY_DELAY_MS);
    }

    private void cancelDecoderRetry() {
        if (decoderRetry == null) return;
        main.removeCallbacks(decoderRetry);
        decoderRetry = null;
    }

    private long playbackHistoryPosition() {
        long duration = player.getDuration();
        return player.getPlaybackState() == Player.STATE_ENDED && duration > 0
                ? duration : player.getCurrentPosition();
    }

    private void savePlaybackSession() {
        if (currentVideo == null || currentVideo.equals(work.transcriptMutation())
                || session.hasTranscriptPreview()) return;
        long version = session.transcriptVersion();
        long position = playbackHistoryPosition();
        work.position = position;
        if (savedTranscriptVersion == version) {
            if (!work.playbackHistoryCleared) {
                sessionStore.savePosition(currentVideo, currentVideoIdentity, position);
            }
        } else {
            sessionStore.save(currentVideo, currentVideoIdentity, position, session,
                    !work.playbackHistoryCleared);
            savedTranscriptVersion = version;
        }
    }

    static final List<String> SOURCE_LANGUAGES = VoskModelStore.CATALOG_LANGUAGES;

    List<String> recognitionLanguages() {
        Set<String> languages = new LinkedHashSet<>(SOURCE_LANGUAGES);
        for (String key : work.models.vosk.installedAddedModels()) {
            languages.add(VoskModelStore.addedLanguage(key));
        }
        return new ArrayList<>(languages);
    }

    String languageName(String code) {
        if ("auto".equals(code)) return ui("lid.auto");
        if (VoskModelStore.isAdded(code)) {
            String name = VoskModelStore.modelName(code);
            String variant = name.startsWith("vosk-model-small-") ? "Vosk Small" : "Vosk";
            return languageName(VoskModelStore.addedLanguage(code)) + " · " + variant;
        }
        if (VoskModelStore.largeModelKeys().contains(code)) {
            return languageName(code.substring(0, code.indexOf('-'))) + " · Vosk Large";
        }
        Locale displayLocale = Locale.forLanguageTag(interfaceLanguages.selected().id);
        Locale languageLocale = Locale.forLanguageTag(code);
        return code.contains("-") ? languageLocale.getDisplayName(displayLocale)
                : languageLocale.getDisplayLanguage(displayLocale);
    }

    Spinner selection(LinearLayout form, String label, List<String> options, int selected) {
        return selection(form, label, options, selected, null);
    }

    Spinner selection(LinearLayout form, String label, List<String> options, int selected,
                              int[] swatches) {
        TextView caption = new TextView(this);
        caption.setText(label);
        caption.setTextSize(settings.textSize(12));
        form.addView(caption);
        Spinner picker = new Spinner(this);
        picker.setPopupBackgroundDrawable(PlayerAppearance.popupBackground(this));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options) {
            @Override @NonNull public View getView(int position, View recycled, @NonNull ViewGroup parent) {
                TextView item = (TextView) super.getView(position, recycled, parent);
                styleItem(item, position);
                return item;
            }

            @Override public View getDropDownView(int position, View recycled, @NonNull ViewGroup parent) {
                TextView item = (TextView) super.getDropDownView(position, recycled, parent);
                styleItem(item, position);
                return item;
            }
            private void styleItem(TextView item, int position) {
                item.setTextSize(settings.textSize(16));
                if (swatches == null) return;
                android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
                dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                dot.setColor(swatches[position]);
                dot.setStroke(dp(1), 0xff666666);
                dot.setBounds(0, 0, dp(14), dp(14));
                item.setCompoundDrawablesRelative(dot, null, null, null);
                item.setCompoundDrawablePadding(dp(8));
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        picker.setAdapter(adapter);
        picker.setSelection(Math.max(0, selected));
        picker.setContentDescription(label);
        picker.setMinimumHeight(dp(48));
        form.addView(picker, new LinearLayout.LayoutParams(-1, -2));
        return picker;
    }

    Spinner languages(LinearLayout form, String label, List<String> codes, String current) {
        List<String> names = new ArrayList<>();
        for (String code : codes) names.add(languageName(code));
        return selection(form, label, names, codes.indexOf(current));
    }

    LinearLayout form() {
        LinearLayout form = column();
        form.setPadding(dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.CONTROL_GAP_DP), dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.CONTROL_GAP_DP));
        return form;
    }

    AlertDialog.Builder sheet(String title, LinearLayout form) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        return new PlayerAppearance.DialogBuilder(this, settings).setTitle(title).setView(scroll);
    }

    void showSheet(AlertDialog.Builder builder) {
        showSheet(builder.create());
    }

    void showSheet(AlertDialog dialog) {
        PlayerAppearance.showDialog(dialog, settings);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(-1, -2);
        }
    }

    List<String> targetLanguages() {
        List<String> codes = new ArrayList<>(M2mModelStore.languages());
        codes.sort((a, b) -> languageName(a).compareToIgnoreCase(languageName(b)));
        return codes;
    }

    private void primaryAction() {
        if (session.busy) return;
        if (session.cues.isEmpty()) {
            chooseTrack();
            return;
        }
        chooseTranslationLanguage();
    }

    private void retryMissingTranslations() {
        if (session.busy || !session.hasTranslationToRetry()) return;
        skippedTranslationVersion = -1;
        updateControls(null);
        showMissingTranslations();
    }

    private void showMissingTranslations() {
        List<TranscriptCue> missing = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (TranscriptCue cue : session.cues) {
            if (!session.needsTranslation(cue)) continue;
            missing.add(cue);
            labels.add(TranscriptParser.formatTime(cue.startMs) + " · "
                    + ui(cue.hasTranslation() ? "review.needs_review" : "transcript.translation_missing") + "\n"
                    + cue.sourceText);
        }
        if (session.failedTask() == VideoSession.Task.TRANSLATION
                && (missing.isEmpty() || !java.util.Objects.equals(session.targetLanguage, session.retryTranslationTarget()))) {
            showTranslationOptions(true);
            return;
        }
        if (missing.isEmpty()) return;
        if (missing.size() == 1
                && session.failedTask() != VideoSession.Task.TRANSLATION) {
            editCueTranslation(missing.get(0));
            return;
        }
        AlertDialog.Builder dialog = new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("review.missing", "count", Integer.toString(missing.size())))
                .setItems(labels.toArray(new String[0]), (window, index) -> editCueTranslation(missing.get(index)))
                .setNegativeButton(ui("common.later"), null)
                .setPositiveButton(ui("transcript.continue_translation"), (window, which) -> showTranslationOptions(true));
        showSheet(dialog);
    }

    private void editCueTranslation(TranscriptCue cue) {
        editCueTranslation(cue, false, null);
    }

    private void editCueTranslation(TranscriptCue cue, boolean improvement, String proposed) {
        if (!session.canEditTranslation(cue)) return;
        LinearLayout form = form();
        List<String> codes = new ArrayList<>(SOURCE_LANGUAGES);
        codes.add(0, "auto");
        Spinner source = languages(form, ui("transcript.source_language"), codes,
                improvement && codes.contains(session.sourceLanguage) ? session.sourceLanguage : settings.sourceLanguage);
        EditText original = new EditText(this);
        original.setHint(ui("player.original_audio"));
        original.setText(cue.sourceText);
        addLabel(form, ui("player.original_audio"));
        form.addView(original);
        if (improvement && cue.hasTranslation()) {
            processingLabel(form, ui("review.current_translation") + "\n" + cue.targetText);
        }
        EditText translation = new EditText(this);
        translation.setHint(ui("transcript.import_translation"));
        translation.setText(proposed == null ? cue.targetText : proposed);
        TextView translationLabel = processingLabel(form, proposed == null ? ui("transcript.edit_translation") : ui("transcript.suggestion"));
        form.addView(translation);

        LinearLayout editor = column();
        ScrollView editorScroll = new ScrollView(this);
        editorScroll.addView(form);
        editor.addView(editorScroll, new LinearLayout.LayoutParams(-1, -2, 1));
        PlayerAppearance.DialogBuilder builder = new PlayerAppearance.DialogBuilder(this, settings);
        builder.getContext().getTheme().applyStyle(R.style.SentenceEditorKeyboard, true);
        AlertDialog dialog = builder
                .setTitle(ui("transcript.process_at", "time", TranscriptParser.formatTime(cue.startMs)))
                .setView(editor).setNegativeButton(ui("common.later"), null)
                .setNeutralButton(ui("common.hide_keyboard"), null).create();
        String action = improvement ? ui("review.generate")
                : session.translationModelUnavailable ? ui("transcript.download_model_and_translate") : ui("transcript.translate_sentence");
        LinearLayout sourceActions = row(form);
        form.setPaddingRelative(form.getPaddingStart(), form.getPaddingTop(), form.getPaddingEnd(), 0);
        button(sourceActions, ui("player.replay"), () -> {
            if (!session.canEditTranslation(cue)) return;
            if (improvement) {
                playImprovementCue(dialog, cue);
                return;
            }
            read = CueTimeline.Mode.OFF;
            speech.stop();
            updateControls(null);
            playbackController.seekTo(cue.startMs);
            requestPlayback();
        });
        Button translate = button(sourceActions, action, () -> {
            if (!session.canEditTranslation(cue)) return;
            String sourceCode = codes.get(source.getSelectedItemPosition());
            if (improvement) {
                previewM2mTranslation(dialog, cue, sourceCode, original, translation, translationLabel);
                return;
            }
            M2mModelStore preferred = work.models.defaults.translation(
                    Task.SENTENCE, work.models, sourceCode, session.targetLanguage);
            dialog.dismiss();
            session.repairTranslation(cue, original.getText().toString().trim(), sourceCode, preferred);
        });
        LinearLayout saveActions = row(editor);
        int inset = dp(PlayerAppearance.HORIZONTAL_INSET_DP);
        saveActions.setPaddingRelative(inset, dp(PlayerAppearance.CONTROL_GAP_DP), inset, 0);
        Button useOriginal = button(saveActions, ui("transcript.use_original"), () -> {
            String text = original.getText().toString();
            if (session.saveTranslation(cue, text, text, TranscriptCue.TranslationOrigin.ORIGINAL)) {
                dialog.dismiss();
            }
        });
        Button save = button(saveActions, ui("transcript.save_translation"), () -> {
            if (session.saveTranslation(cue, original.getText().toString(), translation.getText().toString(),
                    TranscriptCue.TranslationOrigin.MANUAL)) {
                dialog.dismiss();
            }
        });
        stylePrimaryButton(save);
        updateActionsForText(original, translate, useOriginal);
        updateActionsForText(translation, save);
        showSentenceEditor(dialog);
    }

    private void showSentenceEditor(AlertDialog dialog) {
        showSheet(dialog);
        Button hideKeyboard = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        hideKeyboard.setOnClickListener(view -> {
            android.view.Window window = dialog.getWindow();
            if (window != null) WindowCompat.getInsetsController(window, view).hide(WindowInsetsCompat.Type.ime());
        });
    }

    private void previewM2mTranslation(AlertDialog editor, TranscriptCue cue, String sourceCode,
                                       EditText original, EditText translation, TextView translationLabel) {
        if ("auto".equals(sourceCode) || sourceCode.equals(session.targetLanguage)) {
            original.setError(ui("review.different_languages"));
            return;
        }
        boolean available = work.models.readyForTranslation(work.models.m2m);
        boolean allowBackup = TranslationFallback.enabled(this, sourceCode, session.targetLanguage);
        if (!available && !allowBackup) {
            original.setError(ui("review.m2m_requirements"));
            return;
        }
        if (improvementEngine != null) {
            original.setError(ui("review.m2m_already_running"));
            return;
        }
        long version = session.transcriptVersion();
        String input = original.getText().toString().trim();
        String target = session.targetLanguage;
        String rules = improvementRules("translation_corrections_" + target);
        M2mTranslation engine = new M2mTranslation(work.models.m2m);
        AlertDialog progress = new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("transcript.make_suggestion")).setMessage(ui("transcript.m2m_translating"))
                .setNegativeButton(ui("common.stop"), null).create();
        long startedAt = android.os.SystemClock.elapsedRealtime();
        TranslationFallback backup = allowBackup ? new TranslationFallback(this, sourceCode, target) : null;
        boolean[] ready = {false};
        Runnable clock = new Runnable() {
            @Override public void run() {
                if (!progress.isShowing() || destroyed) return;
                long elapsed = android.os.SystemClock.elapsedRealtime() - startedAt;
                if (elapsed >= (allowBackup ? 280_000 : 120_000)) {
                    progress.dismiss();
                    translation.setError(ui("review.m2m_timeout"));
                    return;
                }
                progress.setMessage((backup != null && backup.lastMl ? ui("ml.running")
                        : (ready[0] ? ui("review.generating_one") : ui("models.opening")) + "\nM2M100 INT8") + " · " + TranscriptParser.formatTime(cue.startMs)
                        + "\n" + ui("review.run_elapsed", "time", improvementDuration(elapsed)));
                main.postDelayed(this, 1000);
            }
        };
        progress.setOnDismissListener(window -> {
            main.removeCallbacks(clock);
            if (backup != null) backup.close();
            engine.close();
            if (inlineImprovementDialog == progress) inlineImprovementDialog = null;
        });
        inlineImprovementDialog = progress;
        showSheet(progress);
        clock.run();
        java.util.function.Supplier<com.google.android.gms.tasks.Task<String>> generate =
                () -> engine.prepare().onSuccessTask(ignored -> {
                    ready[0] = true;
                    return engine.translate(sourceCode, target, input);
                });
        if (backup != null) backup.skipPrimary = !available;
        (backup == null ? generate.get() : backup.translate(input, generate, engine::close))
                .addOnCompleteListener(task -> {
                    if (!progress.isShowing()) return;
                    progress.dismiss();
                    if (destroyed || !editor.isShowing() || !session.canEditTranslation(cue)
                            || version != session.transcriptVersion()) return;
                    String result = task.isSuccessful() ? task.getResult() : null;
                    if (result == null || result.trim().isEmpty()) {
                        translation.setError(ui(backup != null && backup.missing ? "ml.missing" : "review.no_m2m_suggestion"));
                        return;
                    }
                    String proposed = TranscriptImprovements.improveText(result, target, rules);
                    translationLabel.setText(ui("transcript.suggestion"));
                    translation.setText(proposed);
                    if ("vi".equals(target) && !VietnameseTranslationQuality.accepts(
                            input, proposed, session.translationGlossary() + "\n" + rules)) {
                        translation.setError(ui("review.check_before_saving"));
                    }
                });
    }

    private void updateActionsForText(EditText field, Button... buttons) {
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                boolean enabled = !s.toString().trim().isEmpty();
                for (Button button : buttons) button.setEnabled(enabled);
            }
            @Override public void afterTextChanged(Editable text) {}
        };
        field.addTextChangedListener(watcher);
        watcher.onTextChanged(field.getText(), 0, 0, field.length());
    }

    private void chooseTranslationLanguage() {
        showTranslationOptions(false);
    }

    private void showTranslationOptions(boolean retry) {
        translationOptionsDialog.show(retry, session, work.models, settings, currentVideo);
    }

    boolean isVideoInactive(Uri video) {
        return destroyed || isFinishing() || !java.util.Objects.equals(video, currentVideo);
    }

    private String detectionLabel(String code) {
        return code == null ? ui("player.buffer_source_required")
                : ui("lid.status", "language", languageName(code), "status", ui("common.auto"));
    }

    private final LanguageProbe languageProbe = new LanguageProbe(main);

    private String trackKey(VideoSession.AudioTrack track) {
        return SpeechLanguage.key(currentVideo, track.index, detector(), currentVideoIdentity);
    }

    private String detectedLanguage(String key) {
        return currentVideoIdentity == null ? languageProbe.cached(key) : SpeechLanguage.cache(this).getString(key, null);
    }

    private void probe(VideoSession.AudioTrack track, java.util.function.Consumer<String> done) {
        WhisperModel detector = detector();
        Uri video = currentVideo;
        String key = SpeechLanguage.key(video, track.index, detector, currentVideoIdentity);
        String hint = captionSourceLanguageTag(track.language);
        session.captionBuffer.releaseIdleTranslation();
        session.captionBuffer.releaseIdleRecognition();
        languageProbe.start(key, currentVideoIdentity == null, cancelled -> {
            try {
                return session.generator.detectLanguage(video, track.index, detector, hint, cancelled);
            } catch (Exception failure) {
                android.util.Log.w("SpeechLanguage", "Cannot decode sample", failure);
                return null;
            }
        }, result -> {
            if (isVideoInactive(video)) return;
            if (currentVideoIdentity != null) {
                android.content.SharedPreferences.Editor cache = SpeechLanguage.cache(this).edit();
                if (result == null) cache.remove(key);
                else cache.putString(key, result);
                cache.apply();
            }
            updatePlaybackLanguages();
            done.accept(result);
        });
    }

    private void installWhisper(WhisperModel model, Uri uri) {
        if (work.models.whisper.active() != null || work.models.downloads.active()) return;
        session.captionBuffer.releaseIdleTranslation();
        session.captionBuffer.releaseIdleRecognition();
        work.models.importWhisper(model, uri);
    }

    private void showWhisperImportResult() {
        if (!started || destroyed) return;
        WhisperTransfer.Result result = work.models.whisper.takeImportResult();
        if (result == null) return;
        boolean installed = result == WhisperTransfer.Result.INSTALLED;
        if (installed) languageProbe.clearFailure();
        storageMessage(ui(installed ? "models.downloaded" : "lid.failed"));
    }

    private WhisperModel detector() {
        return WhisperModel.selected(this, work.models.defaults);
    }

    private String packageSummary(String size, boolean light, boolean installed) {
        return size + " · " + ui(installed ? "models.downloaded" : light ? "models.fast_hint" : "models.quality_hint");
    }

    private void catalogRow(LinearLayout list, AlertDialog dialog, String name, String size,
                            boolean light, boolean installed, Runnable action) {
        ModelListRow row = new ModelListRow(this, settings, name, packageSummary(size, light, installed), false);
        list.addView(row);
        Runnable open = () -> {
            dialog.dismiss();
            action.run();
        };
        row.details.setOnClickListener(view -> open.run());
        iconButton(row, R.drawable.ic_control_more, ui("models.actions", "name", name), false, open);
    }

    private void whisperCatalog() {
        LinearLayout list = form();
        AlertDialog dialog = sheet(ui("models.pack_title", "name", "Whisper"), list)
                .setNegativeButton(ui("common.close"), null).create();
        for (WhisperModel model : WhisperModel.values()) {
            if (model.installed(this)) continue;
            catalogRow(list, dialog, model.title, model.size, model == WhisperModel.TINY, false, () ->
                    showSheet(new PlayerAppearance.DialogBuilder(this, settings).setTitle(model.title)
                            .setItems(new String[]{ui("models.download"), ui("models.import")}, (window, index) -> {
                                if (session.busy || work.models.whisper.active() != null || work.models.downloads.active()) return;
                                if (index == 0) work.models.downloads.enqueue(model.id);
                                else {
                                    pendingWhisperImport = model.id;
                                    pick(whisperPicker, "*/*");
                                }
                            }).setNegativeButton(ui("common.cancel"), null)));
        }
        showSheet(dialog);
    }

    private void whisperMenu(View anchor, ModelListRow row, WhisperModel model) {
        PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
        defaultMenu(popup, model.id, Task.DETECTION);
        modelInfo(popup, row);
        addModelMenuItem(popup, ui("models.export"), android.R.drawable.ic_menu_save,
                PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
            pickModelExport(model.id);
            return true;
        });
        addModelMenuItem(popup, PlayerAppearance.dangerLabel(this, ui("models.delete")),
                R.drawable.ic_control_delete, PlayerAppearance.IconRole.DELETE).setOnMenuItemClickListener(item -> {
            showSheet(new PlayerAppearance.DialogBuilder(this, settings)
                    .positiveRole(PlayerAppearance.ButtonRole.CONFIRM_DELETE)
                    .setTitle(ui("models.delete_dialog", "name", model.title))
                    .setNegativeButton(ui("common.cancel"), null)
                    .setPositiveButton(ui("common.delete"), (dialog, which) -> {
                        if (session.busy) return;
                        if (model.file(this).delete()) work.models.defaults.deleted(model.id);
                        else storageMessage(ui("lid.failed"));
                        renderModels();
                    }));
            return true;
        });
        popup.show();
    }

    private void renderWhisper(boolean enabled) {
        boolean available = enabled && work.models.whisper.active() == null;
        List<WhisperModel> entries = new ArrayList<>(java.util.Arrays.asList(WhisperModel.values()));
        ModelDownloadBackground downloads = work.models.downloads;
        WhisperModel active = work.models.whisper.active() != null ? work.models.whisper.active()
                : downloads.active() ? WhisperModel.from(downloads.model()) : null;
        modelHeader("Whisper", available && entries.stream().anyMatch(model -> !model.installed(this)), this::whisperCatalog);
        entries.removeIf(model -> !model.installed(this) && model != active);
        entries.sort(java.util.Comparator.comparingInt(model -> modelRank(model.id, model == active, true)));
        if (entries.isEmpty()) modelText(ui("models.empty_hint"), false);
        for (WhisperModel model : entries) {
            if (model != entries.get(0)) addModelDivider();
            boolean busy = model == active;
            boolean downloading = busy && model.id.equals(downloads.model()) && downloads.active();
            String status = ui(downloading ? "models.downloading" : busy ? "models.importing"
                    : work.models.recognitionRuntime(model.id).state().label);
            ModelListRow row = modelRowDetails(model.title, status, model.id, busy ? -1 : model.file(this).length(),
                    busy ? PlayerAppearance.StatusIcon.WORKING : PlayerAppearance.StatusIcon.SUCCESS,
                    "Whisper", model.filename, false);
            if (busy) {
                row.progress(work.models.whisper.percent());
                ImageButton cancel = PlayerAppearance.taskCancelButton(this);
                cancel.setEnabled(!work.models.whisper.cancelling());
                cancel.setContentDescription(ui(downloading ? "models.cancel_download" : "models.cancel_import",
                        "name", model.title));
                cancel.setOnClickListener(view -> {
                    if (downloading && model.id.equals(downloads.model())) downloads.cancel();
                    else if (!downloading) work.models.whisper.cancel(model);
                    view.setEnabled(false);
                });
                row.addView(cancel, new LinearLayout.LayoutParams(dp(48), dp(48)));
            } else {
                Button menu = iconButton(row, R.drawable.ic_control_more, ui("models.actions", "name", model.title), false, null);
                menu.setEnabled(available);
                menu.setOnClickListener(anchor -> whisperMenu(anchor, row, model));
            }
        }
    }

    // Keep the request scoped to its original video, track and language while the system downloads.
    void requestVosk(String language, java.util.function.BooleanSupplier current,
                     java.util.function.Consumer<String> ready) {
        requestVosk(language, current, ready, () -> {});
    }

    void requestVosk(String language, java.util.function.BooleanSupplier current,
                     java.util.function.Consumer<String> ready, Runnable transferChanged) {
        if (destroyed || isFinishing() || !current.getAsBoolean()) return;
        OfflineModels models = work.models;
        List<String> installed = models.vosk.availableModelKeys(language);
        if (!installed.isEmpty()) {
            ready.accept(installed.get(0));
            return;
        }
        String key = VoskModelStore.downloadKey(language);
        if (key == null) {
            Toast.makeText(this, ui("models.recognition_missing"), Toast.LENGTH_LONG).show();
            return;
        }
        String transfer = "vosk:" + key;
        Runnable follow = new Runnable() {
            @Override public void run() {
                if (destroyed || isFinishing() || !current.getAsBoolean()) return;
                if (key.equals(models.voskDownloadLanguage)
                        || (transfer.equals(models.downloads.model()) && models.downloads.active())) {
                    main.postDelayed(this, 750);
                    return;
                }
                if (models.vosk.availableModelKeys(language).contains(key) && models.vosk.loadError(key) == null) {
                    ready.accept(key);
                } else {
                    transferChanged.run();
                    Toast.makeText(MainActivity.this, ui("models.download_error"), Toast.LENGTH_LONG).show();
                }
            }
        };
        if (transfer.equals(models.downloads.model()) && models.downloads.active()) {
            transferChanged.run();
            follow.run();
            return;
        }
        new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("models.recognition_download"))
                .setMessage(ui("telegram.vosk_confirm", "language", languageName(language),
                        "model", VoskModelStore.downloadPackage(key)))
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("models.download"), (dialog, which) -> {
                    if (destroyed || !current.getAsBoolean()) return;
                    if (models.downloads.active() || OfflineModels.pending(models.recognition)) {
                        Toast.makeText(this, ui("task.asr_model_busy"), Toast.LENGTH_LONG).show();
                        return;
                    }
                    models.downloadRecognition(key);
                    transferChanged.run();
                    main.post(follow);
                }).show();
    }

    private void chooseTrack() {
        chooseTrack(false);
    }

    private void chooseTrack(boolean videoOnly) {
        List<VideoSession.AudioTrack> tracks = new ArrayList<>(session.tracks);
        if (tracks.isEmpty()) return;
        List<String> labels = new ArrayList<>();
        int playing = playingTrack(tracks);
        for (int i = 0; i < tracks.size(); i++) {
            String label = displayFailure(tracks.get(i).label);
            labels.add(i == playing ? ui("player.active_audio_track", "track", label) : label);
        }
        LinearLayout form = form();
        Spinner track = selection(form, ui("player.audio_track"), labels, Math.max(0, playing));
        List<String> speechLanguages = recognitionLanguages();
        speechLanguages.add(0, "auto");
        Spinner language = languages(form, ui("settings.speech_language"), speechLanguages,
                videoOnly && speechLanguages.contains(session.sourceLanguage)
                        ? session.sourceLanguage : settings.sourceLanguage);
        LinearLayout modelOptions = column();
        form.addView(modelOptions);
        if (!session.cues.isEmpty()) {
            processingLabel(form, transcriptOriginLabel());
            processingLabel(form, ui("transcript.recognition_replaces_current"));
        }
        String action = session.cues.isEmpty() ? ui("transcript.create") : ui("transcript.retry_recognition");
        AlertDialog dialog = sheet(action, form).setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(action, null).create();
        showSheet(dialog);

        Button generate = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        VoskModelStore vosk = work.models.vosk;
        Runnable updateModels = () -> {
            String selected = speechLanguages.get(language.getSelectedItemPosition());
            if ("auto".equals(selected)) {
                modelOptions.removeAllViews();
                VideoSession.AudioTrack audio = tracks.get(track.getSelectedItemPosition());
                String key = trackKey(audio);
                String cached = detectedLanguage(key);
                WhisperModel selectedDetector = detector();
                boolean ready = selectedDetector != null;
                generate.setEnabled(ready);
                if (!ready) {
                    processingLabel(modelOptions, ui("lid.need"));
                    compactButton(modelOptions, ui("lid.add"), () -> {
                        dialog.dismiss();
                        showModels(ModelTab.RECOGNITION, () -> chooseTrack(videoOnly));
                    });
                    return;
                }
                TextView status = createModelText(cached == null ? selectedDetector.title
                        : languageName(cached) + " · " + ui("common.auto"), false);
                modelOptions.addView(status);
                java.util.function.Consumer<String> start = code -> {
                    if (!dialog.isShowing() || session.busy) return;
                    generate.setEnabled(true);
                    if (code == null) {
                        status.setText(ui("player.buffer_source_required"));
                        return;
                    }
                    List<String> keys = vosk.availableModelKeys(code);
                    if (keys.isEmpty()) {
                        status.setText(ui("lid.status", "language", languageName(code),
                                "status", ui("models.recognition_missing")));
                        int request = openRequest;
                        requestVosk(code, () -> request == openRequest && dialog.isShowing()
                                && language.getSelectedItemPosition() == 0
                                && track.getSelectedItemPosition() == tracks.indexOf(audio)
                                && code.equals(detectedLanguage(key)), installed -> {
                            if (session.busy) return;
                            dialog.dismiss();
                            if (!videoOnly) {
                                settings.sourceLanguage = "auto";
                                settings.save(this);
                            }
                            session.generate(audio, code, installed);
                        });
                        return;
                    }
                    dialog.dismiss();
                    if (!videoOnly) {
                        settings.sourceLanguage = "auto";
                        settings.save(this);
                    }
                    storageMessage(languageName(code) + " · " + ui("common.auto"));
                    session.generate(audio, code, keys.get(work.models.defaults.index(Task.TRANSCRIPT, keys, 0)));
                };
                Button retry = compactButton(modelOptions, ui("lid.retry"), null);
                retry.setVisibility(cached == null ? View.GONE : View.VISIBLE);
                java.util.function.Consumer<Boolean> detect = generateAfter -> {
                    if (!generate.isEnabled()) return;
                    retry.setEnabled(false);
                    generate.setEnabled(false);
                    track.setEnabled(false);
                    language.setEnabled(false);
                    status.setText(ui("lid.running"));
                    probe(audio, code -> {
                        retry.setEnabled(true);
                        retry.setVisibility(View.VISIBLE);
                        track.setEnabled(true);
                        language.setEnabled(true);
                        generate.setEnabled(true);
                        if (generateAfter) start.accept(code);
                        else status.setText(detectionLabel(code));
                    });
                };
                retry.setOnClickListener(view -> detect.accept(false));
                generate.setOnClickListener(view -> {
                    String result = detectedLanguage(key);
                    if (result != null) start.accept(result);
                    else detect.accept(true);
                });
                return;
            }
            String large = VoskModelStore.largeModelKey(selected);
            List<String> modelKeys = new ArrayList<>(vosk.availableModelKeys(selected));
            modelOptions.removeAllViews();
            generate.setEnabled(!modelKeys.isEmpty());
            if (modelKeys.isEmpty()) {
                processingLabel(modelOptions, ui("models.recognition_missing"));
                if (VoskModelStore.downloadKey(selected) == null) {
                    compactButton(modelOptions, ui("models.manage"), () -> {
                        dialog.dismiss();
                        showModels(ModelTab.RECOGNITION, () -> chooseTrack(videoOnly));
                    });
                    return;
                }
                generate.setEnabled(true);
                generate.setOnClickListener(view -> {
                    int request = openRequest;
                    int index = track.getSelectedItemPosition();
                    requestVosk(selected, () -> request == openRequest && dialog.isShowing()
                            && index == track.getSelectedItemPosition()
                            && language.getSelectedItemPosition() == speechLanguages.indexOf(selected), installed -> {
                        if (session.busy) return;
                        if (!videoOnly) {
                            settings.sourceLanguage = selected;
                            settings.save(this);
                        }
                        dialog.dismiss();
                        session.generate(tracks.get(index), selected, installed);
                    });
                });
                return;
            }
            int initial = work.models.defaults.index(Task.TRANSCRIPT, modelKeys, 0);
            ModelPicker model = new ModelPicker(modelOptions, ui("models.model_for_run"), Task.TRANSCRIPT, modelKeys, initial);
            model.manageFrom(dialog, () -> chooseTrack(videoOnly));
            android.widget.CheckBox remember = defaultCheck(modelOptions);
            if (large != null && !modelKeys.contains(large)) {
                processingLabel(modelOptions, ui("models.model_not_installed", "model", "Vosk Large"));
            }
            generate.setOnClickListener(view -> {
                String recognitionModel = model.getSelectedItem();
                if (recognitionModel == null) return;
                if (!vosk.isDownloaded(recognitionModel) && !vosk.isBundled(recognitionModel)) {
                    dialog.dismiss();
                    chooseTrack(videoOnly);
                    return;
                }
                if (!videoOnly) {
                    settings.sourceLanguage = selected;
                    settings.save(this);
                }
                dialog.dismiss();
                if (remember.isChecked()) saveDefault(Task.TRANSCRIPT, recognitionModel);
                session.generate(tracks.get(track.getSelectedItemPosition()), selected, recognitionModel);
            });
        };
        track.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateModels.run();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        language.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateModels.run();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {
                modelOptions.removeAllViews();
                generate.setEnabled(false);
            }
        });
        updateModels.run();
    }

    private int playingTrack(List<VideoSession.AudioTrack> tracks) {
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSelected(i)) continue;
                Format format = group.getTrackFormat(i);
                int match = -1;
                for (int index = 0; index < tracks.size(); index++) {
                    VideoSession.AudioTrack track = tracks.get(index);
                    if (!track.mime.equals(format.sampleMimeType)
                            || !audioLanguage(track.language).equals(audioLanguage(format.language))) continue;
                    if (match != -1) return -1;
                    match = index;
                }
                return match;
            }
        }
        return -1;
    }

    private static String audioLanguage(String language) {
        if (language == null || "und".equalsIgnoreCase(language)) return "";
        Locale locale = Locale.forLanguageTag(language);
        try {
            return locale.getISO3Language();
        } catch (java.util.MissingResourceException ex) {
            return locale.getLanguage();
        }
    }

    private boolean isLightTheme(int colorMode) {
        return colorMode == 1 || (colorMode == 2
                && (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                != Configuration.UI_MODE_NIGHT_YES);
    }

    private void selectTheme() {
        lightTheme = isLightTheme(settings.colorMode);
        setTheme(lightTheme ? R.style.AppThemeLight : R.style.AppTheme);
        // Replacing the theme also removes inherited Material attributes from the previous mode.
        getTheme().setTo(PlayerAppearance.theme(this, lightTheme));
    }

    private static WindowInsetsCompat applySystemInsets(View view, WindowInsetsCompat insets) {
        Insets visible = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
        view.setPadding(visible.left, visible.top, visible.right, visible.bottom);
        return insets;
    }

    private void applySystemBars() {
        if (android.os.Build.VERSION.SDK_INT < 35) applyLegacySystemBarColors();
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(lightTheme);
        controller.setAppearanceLightNavigationBars(lightTheme);
        if (fullscreen && settingsScreen == null) {
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_DEFAULT);
            controller.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    @SuppressWarnings("deprecation") // Before edge-to-edge enforcement, the window owns the bar colors.
    private void applyLegacySystemBarColors() {
        getWindow().setStatusBarColor(PlayerAppearance.color(this, android.R.attr.statusBarColor));
        getWindow().setNavigationBarColor(PlayerAppearance.color(this, android.R.attr.navigationBarColor));
    }

    private void refreshAppearance() {
        refreshAppearance(this::showSettings);
    }

    private void refreshAppearance(Runnable openSettings) {
        String currentTitle = title.getText().toString();
        CharSequence currentStatus = status.getText();
        boolean transcriptVisible = transcriptPanel.getVisibility() == View.VISIBLE;
        int transcriptPosition = cueList.getFirstVisiblePosition();
        boolean controllerVisible = controlsAreVisible();
        PlayerView previousView = playerView;
        previousView.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener) null);
        selectTheme();
        boolean settingsOpen = settingsScreen != null;
        AppSettings draft = appearanceDraft;
        installPlayerScreen();
        PlayerView.switchTargetView(playbackController, previousView, playerView);
        playerView.setFullscreenButtonState(fullscreen);
        applySystemBars();
        title.setText(currentTitle);
        status.setText(currentStatus);
        setTranscriptVisible(transcriptVisible);
        if (transcriptVisible) {
            cueList.setSelection(transcriptPosition);
        }
        updateResumeVideo();
        if (hasVideo && controllerVisible) playerView.showController();
        else playerView.hideController();
        updateControls(null);
        sync();
        scheduleControlHide();
        if (draft != null) showAppearance(draft);
        else if (settingsOpen) openSettings.run();
    }

    private String[] appearanceThemes() {
        return new String[]{ui("settings.dark"), ui("settings.light"), ui("settings.system")};
    }

    private String[] appearanceSizes() {
        return new String[]{ui("settings.small"), ui("settings.standard"), ui("settings.large")};
    }

    private String[] appearanceButtons() {
        return new String[]{ui("settings.flat"), ui("settings.outlined"), ui("settings.raised")};
    }

    private void showAppearance() {
        AppSettings draft = new AppSettings();
        draft.colorMode = settings.colorMode;
        draft.buttonStyle = settings.buttonStyle;
        draft.fontSize = settings.fontSize;
        showAppearance(draft);
    }

    private void showAppearance(AppSettings draft) {
        LinearLayout form = form();
        settingsHeading(form, ui("common.preview"));
        LinearLayout preview = column();
        form.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout page = settingsPage(ui("settings.appearance"), form, true);
        appearanceDraft = draft;
        appearancePreview = preview;

        LinearLayout footer = column();
        footer.setPadding(dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.GROUP_GAP_DP), dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.CONTROL_GAP_DP));
        page.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        Button save = compactButton(footer, ui("common.save"), () -> {
            settings.colorMode = draft.colorMode;
            settings.buttonStyle = draft.buttonStyle;
            settings.fontSize = draft.fontSize;
            settings.save(this);
            refreshAppearance();
        });
        save.setGravity(Gravity.CENTER);
        List<RadioGroup> groups = new ArrayList<>();
        Runnable update = () -> {
            updateAppearancePreview(preview, draft);
            if (draft.buttonStyle == AppSettings.BUTTON_FLAT) {
                PlayerAppearance.styleFilledButton(save, PlayerAppearance.ButtonRole.PRIMARY, draft);
            } else {
                PlayerAppearance.styleButton(save, true, draft);
            }
            for (RadioGroup group : groups) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    styleAppearanceChoice((RadioButton) group.getChildAt(i), draft);
                }
            }
            save.setEnabled(hasAppearanceChanges());
        };
        groups.add(appearanceChoices(form, ui("settings.theme"), appearanceThemes(),
                new int[]{R.drawable.ic_theme_dark, R.drawable.ic_theme_light, R.drawable.ic_theme_system},
                draft.colorMode, index -> { draft.colorMode = index; update.run(); }));
        groups.add(appearanceChoices(form, ui("settings.appearance"), appearanceSizes(),
                null, draft.fontSize, index -> { draft.fontSize = index; update.run(); }));
        groups.add(appearanceChoices(form, ui("settings.button_style"), appearanceButtons(),
                null, draft.buttonStyle, index -> { draft.buttonStyle = index; update.run(); }));
        update.run();
    }

    private void settingsHeading(LinearLayout form, String label) {
        TextView heading = new TextView(this);
        heading.setText(label);
        heading.setTextSize(settings.textSize(16));
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setPadding(0, dp(PlayerAppearance.GROUP_GAP_DP), 0, dp(4));
        if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        form.addView(heading);
    }

    private RadioGroup appearanceChoices(LinearLayout form, String label, String[] choices, int[] icons,
                                   int selection, java.util.function.IntConsumer onSelection) {
        settingsHeading(form, label);
        int gap = dp(PlayerAppearance.CONTROL_GAP_DP);
        RadioGroup group = new RadioGroup(this) {
            private final android.text.TextPaint measurePaint = new android.text.TextPaint();

            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int count = getChildCount();
                if (count == 0) {
                    super.onMeasure(widthSpec, heightSpec);
                    return;
                }
                int cellWidth = (View.MeasureSpec.getSize(widthSpec) - gap * (count - 1)) / count;
                boolean fitsInOneRow = true;
                for (int i = 0; i < count; i++) {
                    RadioButton choice = (RadioButton) getChildAt(i);
                    measurePaint.set(choice.getPaint());
                    measurePaint.setTypeface(Typeface.DEFAULT_BOLD);
                    float labelWidth = android.text.Layout.getDesiredWidth(choice.getText(), measurePaint)
                            + choice.getCompoundPaddingLeft() + choice.getCompoundPaddingRight();
                    if (cellWidth < Math.max(dp(48), labelWidth)) {
                        fitsInOneRow = false;
                        break;
                    }
                }
                setOrientation(fitsInOneRow ? HORIZONTAL : VERTICAL);
                for (int i = 0; i < count; i++) {
                    RadioGroup.LayoutParams params =
                            (RadioGroup.LayoutParams) getChildAt(i).getLayoutParams();
                    params.width = fitsInOneRow ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
                    params.weight = fitsInOneRow ? 1 : 0;
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        group.setBaselineAligned(false);
        PlayerAppearance.spaceControls(group);
        for (int i = 0; i < choices.length; i++) {
            RadioButton choice = new RadioButton(this);
            choice.setId(View.generateViewId());
            choice.setText(choices[i]);
            choice.setButtonDrawable(null);
            choice.setGravity(Gravity.CENTER);
            choice.setAllCaps(false);
            choice.setSingleLine(false);
            choice.setPaddingRelative(dp(8), dp(4), dp(8), dp(4));
            if (icons != null) {
                choice.setCompoundDrawablesRelativeWithIntrinsicBounds(0, icons[i], 0, 0);
                choice.setCompoundDrawablePadding(dp(4));
            }
            group.addView(choice, new RadioGroup.LayoutParams(-1, -2));
        }
        group.check(group.getChildAt(selection).getId());
        group.setOnCheckedChangeListener((view, id) -> {
            for (int i = 0; i < view.getChildCount(); i++) {
                RadioButton choice = (RadioButton) view.getChildAt(i);
                if (choice.getId() == id) {
                    onSelection.accept(i);
                    break;
                }
            }
        });
        form.addView(group, new LinearLayout.LayoutParams(-1, -2));
        return group;
    }

    private void styleAppearanceChoice(RadioButton choice, AppSettings draft) {
        PlayerAppearance.styleButton(choice, PlayerAppearance.ButtonRole.SECONDARY, draft);
        choice.setTypeface(choice.isChecked() ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    private void updateAppearancePreview(LinearLayout preview, AppSettings draft) {
        android.view.ContextThemeWrapper context = new android.view.ContextThemeWrapper(this,
                PlayerAppearance.theme(this, isLightTheme(draft.colorMode)));
        preview.removeAllViews();
        android.graphics.drawable.GradientDrawable card = new android.graphics.drawable.GradientDrawable();
        card.setColor(PlayerAppearance.color(context, android.R.attr.colorBackground));
        card.setCornerRadius(dp(12));
        card.setStroke(dp(1), PlayerAppearance.color(context, R.attr.playerSelection));
        preview.setBackground(card);
        int horizontalPadding = dp(draft.controlSpacing(12));
        int verticalPadding = dp(draft.controlSpacing(10));
        preview.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding);
        TextView sampleTitle = new TextView(context);
        sampleTitle.setText(ui("settings.sample_video"));
        sampleTitle.setTextSize(draft.textSize(16));
        preview.addView(sampleTitle);

        LinearLayout controls = row(preview);
        PlayerAppearance.spaceControls(controls);
        ((LinearLayout.LayoutParams) controls.getLayoutParams()).topMargin =
                dp(PlayerAppearance.CONTROL_GAP_DP);
        int[] icons = {R.drawable.ic_control_captions, R.drawable.ic_control_mute};
        String[] labels = {ui("player.subtitles"), ui("transcript.speak")};
        for (int i = 0; i < icons.length; i++) {
            Button sample = new Button(context);
            PlayerAppearance.styleButton(sample, false, draft);
            sample.setText(labels[i]);
            sample.setSelected(i == 0);
            sample.setAllCaps(false);
            sample.setClickable(false);
            sample.setFocusable(false);
            sample.setMinWidth(0);
            sample.setMinimumWidth(0);
            sample.setMinHeight(dp(48));
            sample.setMinimumHeight(dp(48));
            int sidePadding = dp(draft.controlSpacing(4));
            int topBottomPadding = dp(draft.controlSpacing(6));
            sample.setPadding(sidePadding, topBottomPadding, sidePadding, topBottomPadding);
            setControlIcon(sample, icons[i], draft.textSize(20));
            TextViewCompat.setCompoundDrawableTintList(sample, PlayerAppearance.controlIconTint(context));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            controls.addView(sample, params);
        }
    }

    private boolean hasAppearanceChanges() {
        return appearanceDraft != null && (appearanceDraft.colorMode != settings.colorMode
                || appearanceDraft.buttonStyle != settings.buttonStyle
                || appearanceDraft.fontSize != settings.fontSize);
    }

    private void leaveSettingsDetail() {
        if (work.transcriptMutation() != null) return;
        if (settingsParent != null) {
            settingsParent.run();
            return;
        }
        boolean languageChanged = languageSettingsChanged != null && languageSettingsChanged.getAsBoolean();
        boolean audioChanged = audioSettingsChanged != null && audioSettingsChanged.getAsBoolean();
        if (!languageChanged && !audioChanged && !hasAppearanceChanges()) {
            showSettings();
            return;
        }
        new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(audioChanged ? ui("settings.discard_audio") : languageChanged
                        ? ui("settings.discard_languages") : ui("settings.discard_appearance"))
                .setNegativeButton(ui("settings.keep_editing"), null)
                .setPositiveButton(ui("common.discard"), (dialog, which) -> showSettings())
                .show();
    }

    private void installPlayerScreen() {
        clearAudioSettings();
        screenHost = new FrameLayout(this);
        screenHost.addView(buildContent(), new FrameLayout.LayoutParams(-1, -1));
        settingsScreen = null;
        languageSettingsChanged = null;
        modelForm = null;
        telegramSettingsStatus = null;
        telegramSettingsDescription = null;
        telegramSettingsProgress = null;
        telegramSettingsAction = null;
        telegramSettingsLogout = null;
        telegramSettingsProfile = null;
        telegramSettingsAvatar = null;
        telegramProfileClient = null;
        setContentView(screenHost);
    }

    private void closeSettings() {
        clearAudioSettings();
        storagePage = null;
        measureStorage = null;
        screenHost.removeView(settingsScreen);
        settingsScreen = null;
        languageSettingsChanged = null;
        modelForm = null;
        telegramSettingsStatus = null;
        telegramSettingsDescription = null;
        telegramSettingsProgress = null;
        telegramSettingsAction = null;
        telegramSettingsLogout = null;
        telegramSettingsProfile = null;
        telegramSettingsAvatar = null;
        telegramProfileClient = null;
        screenHost.getChildAt(0).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        ((ViewGroup) screenHost.getChildAt(0)).setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        applySystemBars();
        scheduleControlHide();
    }

    private LinearLayout settingsPage(String heading, LinearLayout form, boolean detail) {
        return settingsPage(heading, form, detail, true);
    }

    private LinearLayout settingsPage(String heading, LinearLayout form, boolean detail, boolean scrollContent) {
        clearAudioSettings();
        storagePage = null;
        measureStorage = null;
        if (settingsScreen != null) screenHost.removeView(settingsScreen);
        languageSettingsChanged = null;
        appearanceDraft = null;
        appearancePreview = null;
        modelForm = null;
        telegramSettingsStatus = null;
        telegramSettingsDescription = null;
        telegramSettingsProgress = null;
        telegramSettingsAction = null;
        telegramSettingsLogout = null;
        telegramSettingsProfile = null;
        telegramSettingsAvatar = null;
        telegramProfileClient = null;
        settingsDetail = detail;
        settingsParent = null;
        LinearLayout page = column();
        page.setBackgroundColor(PlayerAppearance.color(this, android.R.attr.colorBackground));
        page.setClickable(true);
        ViewCompat.setOnApplyWindowInsetsListener(page, MainActivity::applySystemInsets);
        View back = PlayerAppearance.addPageHeader(page, settings, heading,
                detail ? this::leaveSettingsDetail : this::closeSettings);
        if (scrollContent) {
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.addView(form);
            page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            page.addView(form, new LinearLayout.LayoutParams(-1, -2));
        }
        settingsScreen = page;
        screenHost.getChildAt(0).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ((ViewGroup) screenHost.getChildAt(0)).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        screenHost.addView(page, new FrameLayout.LayoutParams(-1, -1));
        page.requestApplyInsets();
        applySystemBars();
        back.requestFocus();
        return page;
    }

    private Button settingsEditor(String title, LinearLayout form, Runnable commit) {
        return addSettingsEditorFooter(settingsPage(title, form, true), this::showSettings, commit);
    }

    private Button addSettingsEditorFooter(LinearLayout page, Runnable cancel, Runnable commit) {
        LinearLayout footer = row(page);
        footer.setPadding(dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.GROUP_GAP_DP), dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.CONTROL_GAP_DP));
        button(footer, ui("common.cancel"), cancel);
        Button save = button(footer, ui("common.save"), commit);
        stylePrimaryButton(save);
        save.setEnabled(false);
        return save;
    }

    private void watchSettingsSelection(Runnable refresh, Spinner... fields) {
        android.widget.AdapterView.OnItemSelectedListener listener = new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                refresh.run();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        };
        for (Spinner field : fields) field.setOnItemSelectedListener(listener);
    }

    private Button settingsEntry(LinearLayout form, int icon, String title, String summary, Runnable action) {
        Button entry = compactButton(form, settingsEntryText(title, summary), action);
        setLeadingIcon(entry, icon);
        entry.setPadding(dp(12), dp(10), dp(12), dp(10));
        return entry;
    }

    private CharSequence settingsEntryText(String title, String summary) {
        SpannableString label = new SpannableString(title + "  ›\n" + summary);
        int start = label.length() - summary.length();
        label.setSpan(new ForegroundColorSpan(PlayerAppearance.color(this, android.R.attr.textColorSecondary)),
                start, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new android.text.style.RelativeSizeSpan(0.9f),
                start, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }

    private void showGuide(boolean modelsExpanded) {
        LinearLayout form = form();
        settingsPage(ui("settings.guide"), form, true);
        compactButton(form, ui("settings.privacy"), () -> {
            Uri policy = Uri.parse("https://github.com/khoalpa/ai.player.android/blob/main/docs/privacy-policy.md");
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, policy));
            } catch (android.content.ActivityNotFoundException unavailable) {
                Toast.makeText(this, ui("guide.no_browser"), Toast.LENGTH_SHORT).show();
            }
        });
        guideSection(form, ui("guide.quick_title"), ui("guide.quick"), !modelsExpanded);
        guideSection(form, ui("interface.title"), ui("guide.interface_language"), false);
        guideSection(form, ui("guide.videos_title"), ui("guide.videos"), false);
        guideSection(form, ui("guide.captions_title"), ui("guide.captions"), false);
        guideSection(form, ui("player.buffer_before_play"), ui("guide.caption_buffer"), false);
        guideSection(form, ui("guide.offline_title"), ui("guide.offline"), false);
        guideSection(form, ui("guide.manual_title"), ui("guide.manual"), false);
        guideSection(form, ui("guide.improve_title"), ui("guide.improve"), false);
        LinearLayout models = guideSection(form, ui("guide.models_title"), ui("guide.models"), modelsExpanded);
        compactButton(models, ui("models.open"),
                () -> showModels(ModelTab.TRANSLATION, () -> showGuide(true)));
        guideSection(form, ui("guide.tasks_title"), ui("guide.tasks"), false);
        guideSection(form, ui("guide.updates_title"), ui("guide.updates"), false);
        guideSection(form, ui("settings.storage"), ui("guide.storage"), false);
        guideSection(form, ui("guide.troubleshoot_title"), ui("guide.troubleshoot"), false);
    }

    private LinearLayout guideSection(LinearLayout form, String heading, String instructions, boolean expanded) {
        LinearLayout content = column();
        Button header = compactButton(form, heading + (expanded ? "  ▾" : "  ▸"), null);
        header.setContentDescription(heading + ", " + ui(expanded ? "common.expanded" : "common.collapsed"));
        header.setOnClickListener(view -> {
            boolean opening = content.getVisibility() == View.GONE;
            content.setVisibility(opening ? View.VISIBLE : View.GONE);
            header.setText(getString(opening ? R.string.section_expanded : R.string.section_collapsed, heading));
            header.setContentDescription(heading + ", " + ui(opening ? "common.expanded" : "common.collapsed"));
        });
        header.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        if (android.os.Build.VERSION.SDK_INT >= 28) header.setAccessibilityHeading(true);
        content.setPadding(dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.CONTROL_GAP_DP), dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.GROUP_GAP_DP));
        TextView body = new TextView(this);
        body.setText(instructions);
        body.setTextSize(settings.textSize(14));
        content.addView(body);
        content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        form.addView(content, new LinearLayout.LayoutParams(-1, -2));
        return content;
    }

    private void showSettings() {
        LinearLayout form = form();
        settingsPage(ui("settings.title"), form, false);
        String color = appearanceThemes()[settings.colorMode];
        String font = appearanceSizes()[settings.fontSize];
        settingsHeading(form, ui("settings.group_display"));
        settingsEntry(form, R.drawable.ic_control_appearance, ui("settings.appearance"),
                color + " · " + appearanceButtons()[settings.buttonStyle] + " · " + font,
                this::showAppearance);
        settingsEntry(form, R.drawable.ic_control_appearance, ui("interface.title"),
                interfaceLanguages.selected().name, this::showInterfaceLanguages);
        settingsHeading(form, ui("settings.group_playback"));
        settingsEntry(form, R.drawable.ic_control_captions, ui("settings.subtitles"),
                ui("settings.subtitle_summary", "source", languageName(settings.sourceLanguage),
                        "target", languageName(settings.targetLanguage), "size", String.valueOf(settings.subtitleSize)), this::showLanguageSettings);
        settingsEntry(form, R.drawable.ic_control_voice, ui("settings.audio"),
                ui("settings.audio_summary", "video", String.valueOf(settings.sourceVolume),
                        "voice", String.valueOf(settings.dubbingVolume)),
                this::showAudioSettings);
        settingsHeading(form, ui("settings.group_data"));
        settingsEntry(form, R.drawable.ic_control_download, ui("settings.models"),
                ui("models.recognition") + " · " + ui("models.offline") + " · " + ui("models.voices"), this::showModels);
        Button storage = settingsEntry(form, R.drawable.ic_control_info, ui("settings.storage"),
                ui("storage.measuring"), this::showStorage);
        loadStorage((usage, entries) -> {
            if (storage.isAttachedToWindow()) storage.setText(settingsEntryText(ui("settings.storage"),
                    ui("storage.measured_size", "size", storageSize(usage.total()))));
        });
        settingsEntry(form, R.drawable.ic_control_telegram, ui("settings.telegram"),
                ui("settings.telegram_summary"), this::showTelegramSettings);
        AppBuildInfo build = new AppBuildInfo(this);
        settingsHeading(form, ui("settings.group_app"));
        settingsEntry(form, R.drawable.ic_control_info, ui("settings.about"), build.summary,
                () -> showBuildSettings(build, false));
        settingsEntry(form, R.drawable.ic_control_info, ui("settings.guide"), "", () -> showGuide(false));
        settingsEntry(form, R.drawable.ic_control_refresh, ui("settings.restore_defaults"),
                ui("settings.restore_defaults_summary"), this::confirmRestoreDefaults);
    }

    private void confirmRestoreDefaults() {
        new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("settings.restore_defaults"))
                .setMessage(ui("settings.restore_defaults_message"))
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("settings.restore_defaults_confirm"), (dialog, which) -> restoreDefaults())
                .show();
    }

    private void restoreDefaults() {
        String message = ui("settings.defaults_restored");
        settings.restoreDefaults(this);
        interfaceLanguages.restoreDefault();
        work.models.restoreDefaultSelection();
        session.captionBuffer.clear();
        speech.stop();
        bufferedSpeech.reset();
        refreshAppearance();
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show();
    }

    private View storagePage;

    String ui(String key) {
        return interfaceLanguages.text(key);
    }

    String displayFailure(String message) {
        return UiText.render(StorageSpace.display(this, message, interfaceLanguages), this::ui);
    }

    InterfaceLanguages interfaceLanguages() {
        return interfaceLanguages;
    }

    String ui(String key, String... arguments) {
        String label = ui(key);
        for (int index = 0; index < arguments.length; index += 2) {
            label = label.replace("{" + arguments[index] + "}", arguments[index + 1]);
        }
        return label;
    }

    private void showInterfaceLanguages() {
        LinearLayout form = form();
        settingsPage(ui("interface.title"), form, true);
        List<InterfaceLanguages.Pack> packs = interfaceLanguages.all();
        boolean hasCustom = packs.stream().anyMatch(pack -> !pack.builtIn());
        if (hasCustom) settingsHeading(form, ui("interface.built_in"));
        for (InterfaceLanguages.Pack pack : packs) {
            if (pack.builtIn()) addInterfaceLanguageRow(form, pack);
        }
        if (hasCustom) {
            settingsHeading(form, ui("interface.custom"));
            for (InterfaceLanguages.Pack pack : packs) {
                if (!pack.builtIn()) addInterfaceLanguageRow(form, pack);
            }
        }
        addInterfaceLanguageActions(form);
    }

    private void addInterfaceLanguageActions(LinearLayout form) {
        int gap = dp(PlayerAppearance.CONTROL_GAP_DP);
        LinearLayout actions = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                View add = getChildAt(0);
                View importFile = getChildAt(1);
                int naturalSizeSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
                add.measure(naturalSizeSpec, naturalSizeSpec);
                importFile.measure(naturalSizeSpec, naturalSizeSpec);
                boolean stacked = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                        && 2 * Math.max(add.getMeasuredWidth(), importFile.getMeasuredWidth()) + gap
                        > MeasureSpec.getSize(widthSpec);
                setOrientation(stacked ? VERTICAL : HORIZONTAL);
                for (int index = 0; index < getChildCount(); index++) {
                    LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) getChildAt(index).getLayoutParams();
                    params.width = stacked ? LinearLayout.LayoutParams.MATCH_PARENT : 0;
                    params.weight = stacked ? 0 : 1;
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(-1, -2);
        placement.topMargin = gap;
        form.addView(actions, placement);
        Button add = compactButton(actions, "＋ " + ui("interface.add"), () -> editInterfaceLanguage(null, true));
        add.setContentDescription(ui("interface.add"));
        Button importFile = compactButton(actions, ui("interface.import_short"), () -> pick(interfaceLanguageImporter, "*/*"));
        setLeadingIcon(importFile, R.drawable.ic_control_download);
        importFile.setContentDescription(ui("interface.import"));
    }

    private void addInterfaceLanguageRow(LinearLayout form, InterfaceLanguages.Pack pack) {
        LinearLayout row = row(form);
        row.setGravity(Gravity.CENTER_VERTICAL);
        boolean selected = pack.id.equals(interfaceLanguages.selected().id);
        Button choice = new Button(this);
        choice.setText(selected ? pack.name + "  ✓" : pack.name);
        choice.setTextSize(settings.textSize(16));
        choice.setAllCaps(false);
        choice.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        choice.setMinHeight(dp(PlayerAppearance.MIN_TOUCH_DP));
        choice.setPaddingRelative(dp(8), dp(6), dp(8), dp(6));
        choice.setStateListAnimator(null);
        android.util.TypedValue background = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, background, true)) {
            choice.setBackgroundResource(background.resourceId);
        } else {
            choice.setBackground(null);
        }
        choice.setTextColor(PlayerAppearance.color(this, selected
                ? R.attr.playerButtonAccentInk : android.R.attr.textColorPrimary));
        choice.setOnClickListener(view -> {
            if (selected) return;
            interfaceLanguages.select(pack);
            refreshInterfaceLanguage();
        });
        row.addView(choice, new LinearLayout.LayoutParams(0, -2, 1));
        choice.setSelected(selected);
        choice.setContentDescription(selected ? pack.name + " · " + ui("interface.selected") : pack.name);
        Button menu = iconButton(row, R.drawable.ic_control_more, ui("common.options") + " · " + pack.name,
                false, null);
        menu.setOnClickListener(anchor -> {
            PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
            popup.add(ui("interface.export")).setOnMenuItemClickListener(item -> {
                pendingInterfaceLanguageExport = pack.id;
                interfaceLanguageExporter.launch(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, pack.id + ".json"));
                return true;
            });
            popup.add(ui(pack.builtIn() ? "interface.copy" : "common.edit")).setOnMenuItemClickListener(item -> {
                editInterfaceLanguage(pack, pack.builtIn());
                return true;
            });
            if (!pack.builtIn()) {
                popup.add(ui("common.delete")).setOnMenuItemClickListener(item -> {
                    confirmDeleteInterfaceLanguage(pack);
                    return true;
                });
            }
            popup.show();
        });
    }

    private void refreshInterfaceLanguage() {
        if (settingsScreen == null) {
            refreshAppearance();
            showInterfaceLanguages();
        } else {
            refreshAppearance(this::showInterfaceLanguages);
        }
    }

    private void confirmDeleteInterfaceLanguage(InterfaceLanguages.Pack pack) {
        boolean selected = pack.id.equals(interfaceLanguages.selected().id);
        new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("interface.delete"))
                .setMessage(selected ? pack.name + "\n" + ui("interface.delete_selected") : pack.name)
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.delete"), (dialog, which) -> {
                    try {
                        interfaceLanguages.delete(pack);
                        if (selected) refreshInterfaceLanguage();
                        else showInterfaceLanguages();
                    } catch (java.io.IOException e) {
                        interfaceLanguageError("interface.write_error");
                    }
                }).show();
    }

    private void importInterfaceLanguage(Uri uri) {
        storageIo.execute(() -> {
            InterfaceLanguages.Pack pack;
            try (java.io.InputStream input = getContentResolver().openInputStream(uri)) {
                pack = interfaceLanguages.read(input);
            } catch (java.io.IOException | SecurityException e) {
                main.post(() -> {
                    if (!destroyed) interfaceLanguageError("interface.invalid_file");
                });
                return;
            }
            main.post(() -> {
                if (!destroyed) previewInterfaceLanguage(pack);
            });
        });
    }

    private void previewInterfaceLanguage(InterfaceLanguages.Pack pack) {
        showInterfaceLanguages();
        long translated = interfaceLanguages.sourceLabels().keySet().stream().filter(pack.labels::containsKey).count();
        String summary = pack.name + " (" + pack.id + ")\n"
                + ui("interface.label_count", "count", Long.toString(translated));
        PlayerAppearance.DialogBuilder dialog = new PlayerAppearance.DialogBuilder(this, settings);
        dialog.setTitle(ui("interface.import")).setMessage(summary)
                .setNegativeButton(ui("common.cancel"), null);
        InterfaceLanguages.Pack existing = interfaceLanguages.get(pack.id);
        if (existing != null && existing.builtIn()) {
            dialog.setPositiveButton(ui("interface.copy"), (window, which) -> editInterfaceLanguage(pack, true));
        } else if (existing != null) {
            dialog.setNeutralButton(ui("interface.copy"), (window, which) -> editInterfaceLanguage(pack, true));
            dialog.setPositiveButton(ui("interface.replace"), (window, which) -> saveInterfaceLanguage(pack));
        } else {
            dialog.setPositiveButton(ui("common.import"), (window, which) -> saveInterfaceLanguage(pack));
        }
        dialog.show();
    }

    private void exportInterfaceLanguage(InterfaceLanguages.Pack pack, Uri uri) {
        storageIo.execute(() -> {
            try {
                byte[] data = InterfaceLanguages.encode(pack);
                try (java.io.OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new java.io.IOException("Missing output");
                    output.write(data);
                }
                main.post(() -> {
                    if (!destroyed) Toast.makeText(this, ui("interface.exported"), Toast.LENGTH_SHORT).show();
                });
            } catch (java.io.IOException | SecurityException e) {
                main.post(() -> {
                    if (!destroyed) interfaceLanguageError("interface.write_error");
                });
            }
        });
    }

    private void interfaceLanguageError(String key) {
        new PlayerAppearance.DialogBuilder(this, settings)
                .setMessage(ui(key)).setPositiveButton(ui("common.ok"), null).show();
    }

    private void saveInterfaceLanguage(InterfaceLanguages.Pack pack) {
        try {
            interfaceLanguages.save(pack);
            if (pack.id.equals(interfaceLanguages.selected().id)) refreshInterfaceLanguage();
            else showInterfaceLanguages();
        } catch (InterfaceLanguages.LanguageFileTooLarge e) {
            interfaceLanguageError("interface.file_too_large");
        } catch (java.io.IOException e) {
            interfaceLanguageError("interface.write_error");
        }
    }

    private void editInterfaceLanguage(InterfaceLanguages.Pack original, boolean newPack) {
        LinearLayout form = form();
        java.util.Map<String, String> draft = new java.util.LinkedHashMap<>();
        if (original != null) draft.putAll(original.labels);
        LinearLayout content = column();
        LinearLayout page = settingsPage(ui(newPack ? "interface.add" : "common.edit"), content, true, false);
        content.getLayoutParams().height = 0;
        ((LinearLayout.LayoutParams) content.getLayoutParams()).weight = 1;
        EditText code = interfaceLanguageField(form, "interface.code");
        code.setSingleLine(true);
        if (!newPack && original != null) code.setText(original.id);
        code.setEnabled(newPack);
        EditText name = interfaceLanguageField(form, "interface.name");
        name.setSingleLine(true);
        if (original != null) name.setText(original.name);
        EditText search = interfaceLanguageField(form, "interface.search");
        search.setSingleLine(true);
        android.widget.CheckBox missing = new android.widget.CheckBox(this);
        missing.setText(ui("interface.missing"));
        missing.setButtonTintList(PlayerAppearance.controlIconTint(this));
        form.addView(missing);
        android.widget.ListView labels = new android.widget.ListView(this);
        labels.setDivider(null);
        labels.setItemsCanFocus(true);
        labels.addHeaderView(form, null, false);
        content.addView(labels, new LinearLayout.LayoutParams(-1, -1));
        InterfaceLabelAdapter adapter = new InterfaceLabelAdapter(draft);
        labels.setAdapter(adapter);
        Runnable filter = () -> adapter.filter(search.getText().toString(), missing.isChecked());
        missing.setOnCheckedChangeListener((view, checked) -> filter.run());
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filter.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        filter.run();

        String initialCode = code.getText().toString();
        String initialName = name.getText().toString();
        java.util.Map<String, String> initialLabels = new java.util.LinkedHashMap<>(draft);
        Runnable cancel = () -> {
            if (initialCode.contentEquals(code.getText()) && initialName.contentEquals(name.getText())
                    && initialLabels.equals(draft)) {
                showInterfaceLanguages();
                return;
            }
            new PlayerAppearance.DialogBuilder(this, settings)
                    .setTitle(ui("settings.discard_audio"))
                    .setNegativeButton(ui("settings.keep_editing"), null)
                    .setPositiveButton(ui("common.discard"), (dialog, which) -> showInterfaceLanguages())
                    .show();
        };
        settingsParent = cancel;

        Button save = addSettingsEditorFooter(page, cancel, () -> {
            String id = code.getText().toString().trim().toLowerCase(Locale.ROOT);
            String label = name.getText().toString().trim();
            saveInterfaceLanguage(new InterfaceLanguages.Pack(id, label, draft));
        });
        TextWatcher validate = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                String id = code.getText().toString().trim().toLowerCase(Locale.ROOT);
                String label = name.getText().toString().trim();
                boolean validCode = InterfaceLanguages.validId(id)
                        && (!newPack || interfaceLanguages.get(id) == null);
                code.setError(id.isEmpty() || validCode ? null : ui("interface.invalid_code"));
                name.setError(label.length() <= 80 ? null : ui("interface.invalid_name"));
                save.setEnabled(validCode && !label.isEmpty() && label.length() <= 80);
            }
        };
        code.addTextChangedListener(validate);
        name.addTextChangedListener(validate);
        validate.afterTextChanged(name.getText());
    }

    private EditText interfaceLanguageField(LinearLayout form, String hint) {
        EditText field = new EditText(this);
        field.setHint(ui(hint));
        form.addView(field);
        return field;
    }

    private final class InterfaceLabelAdapter extends android.widget.BaseAdapter {
        private final java.util.Map<String, String> draft;
        private final java.util.Map<String, String> sources = interfaceLanguages.sourceLabels();
        private final List<String> keys = new ArrayList<>();
        private String query = "";
        private boolean missing;

        InterfaceLabelAdapter(java.util.Map<String, String> draft) {
            this.draft = draft;
        }

        void filter(String query, boolean missing) {
            this.query = query.trim().toLowerCase(Locale.ROOT);
            this.missing = missing;
            keys.clear();
            sources.forEach((key, source) -> {
                String translation = draft.get(key);
                if ((!missing || translation == null) && (key.contains(this.query)
                        || source.toLowerCase(Locale.ROOT).contains(this.query)
                        || (translation != null && translation.toLowerCase(Locale.ROOT).contains(this.query)))) {
                    keys.add(key);
                }
            });
            notifyDataSetChanged();
        }

        @Override public int getCount() { return keys.size(); }
        @Override public String getItem(int position) { return keys.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            LinearLayout row;
            Button button;
            if (recycled == null) {
                row = column();
                int inset = dp(PlayerAppearance.HORIZONTAL_INSET_DP);
                row.setPadding(inset, 0, inset, 0);
                button = compactButton(row, "", null);
            } else {
                row = (LinearLayout) recycled;
                button = (Button) row.getChildAt(0);
            }
            String key = getItem(position);
            String source = sources.get(key);
            String translation = draft.get(key);
            button.setText(getString(R.string.text_two_lines, source,
                    translation == null ? ui("interface.untranslated") : translation));
            button.setOnClickListener(view -> editLabel(key, source, translation));
            return row;
        }

        private void editLabel(String key, String source, String translation) {
            LinearLayout body = form();
            addLabel(body, key);
            EditText field = interfaceLanguageField(body, "interface.translation");
            field.setText(translation);
            AlertDialog dialog = new PlayerAppearance.DialogBuilder(MainActivity.this, settings)
                    .setTitle(source).setView(body)
                    .setNegativeButton(ui("common.cancel"), null)
                    .setPositiveButton(ui("common.save"), null).show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                String value = field.getText().toString().trim();
                if (!value.isEmpty() && !interfaceLanguages.validLabel(key, value)) {
                    field.setError(ui("interface.invalid_file"));
                    return;
                }
                if (value.isEmpty()) draft.remove(key);
                else draft.put(key, value);
                dialog.dismiss();
                filter(query, missing);
            });
        }
    }
    private Runnable measureStorage;
    private int storageMeasurement;

    private static final class StorageUsage {
        int videos;
        long videoBytes;
        long transcriptBytes;
        long modelBytes;
        long translationModelBytes;
        long cacheBytes;
        long deviceTotal;
        long deviceFree;
        long availableRam = -1;
        long measuredAt;

        long total() {
            return videoBytes + transcriptBytes + modelBytes + translationModelBytes + cacheBytes;
        }
    }

    private void loadStorage(java.util.function.BiConsumer<StorageUsage,
            List<PlaybackSessionStore.StoredTranscript>> ready) {
        sessionStore.inspect(entries -> {
            if (destroyed) return;
            storageIo.execute(() -> {
                StorageUsage usage = new StorageUsage();
                File[] videos = videoStore.list();
                usage.videos = videos.length;
                for (File file : videos) usage.videoBytes += file.length();
                for (PlaybackSessionStore.StoredTranscript entry : entries) usage.transcriptBytes += entry.bytes;
                usage.modelBytes = work.models.vosk.downloadedBytes();
                for (WhisperModel model : WhisperModel.values()) usage.modelBytes += model.file(this).length();
                usage.translationModelBytes = work.models.translationModelBytes();
                usage.cacheBytes = session.transcriptCacheBytes(false);
                try {
                    android.os.StatFs volume = new android.os.StatFs(getFilesDir().getAbsolutePath());
                    usage.deviceTotal = volume.getTotalBytes();
                    usage.deviceFree = Math.min(usage.deviceTotal, volume.getAvailableBytes());
                } catch (IllegalArgumentException | SecurityException ignored) {
                    // The device volume can be unavailable independently of the app's measurements.
                }
                android.app.ActivityManager activityManager = getSystemService(android.app.ActivityManager.class);
                if (activityManager != null) {
                    android.app.ActivityManager.MemoryInfo memory = new android.app.ActivityManager.MemoryInfo();
                    activityManager.getMemoryInfo(memory);
                    if (memory.totalMem > 0) usage.availableRam = memory.availMem;
                }
                usage.measuredAt = System.currentTimeMillis();
                runOnUiThread(() -> { if (!destroyed) ready.accept(usage, entries); });
            });
        });
    }

    String storageSize(long bytes) {
        return android.text.format.Formatter.formatFileSize(this, bytes);
    }

    void openStorageFromDownload() {
        boolean fromPlayer = settingsScreen == null;
        showStorage();
        if (fromPlayer) settingsParent = this::closeSettings;
    }

    private void refreshVisibleStorage() {
        if (!destroyed && storagePage != null && settingsScreen == storagePage) measureStorage.run();
    }

    private void showStorage() {
        LinearLayout form = form();
        View page = settingsPage(ui("settings.storage"), form, true);
        storagePage = page;
        settingsEntry(form, R.drawable.ic_control_delete, ui("storage.clear_history"),
                ui("home.recent") + " · " + ui("home.recent_tasks") + " · " + ui("storage.history_telegram"), this::showClearActivityHistory);
        LinearLayout content = column();
        LinearLayout measurementRow = new LinearLayout(this);
        measurementRow.setGravity(Gravity.CENTER_VERTICAL);
        form.addView(measurementRow, 0, new LinearLayout.LayoutParams(-1, -2));
        form.addView(content, 1, new LinearLayout.LayoutParams(-1, -2));
        TextView measurement = new TextView(this);
        measurement.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        measurementRow.addView(measurement, new LinearLayout.LayoutParams(0, -2, 1f));

        FrameLayout refreshSlot = new FrameLayout(this);
        measurementRow.addView(refreshSlot, new LinearLayout.LayoutParams(dp(48), dp(48)));
        ImageButton refresh = new ImageButton(this);
        refresh.setImageResource(R.drawable.ic_control_refresh);
        refresh.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        refresh.setImageTintList(PlayerAppearance.controlIconTint(this));
        android.util.TypedValue selectable = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)) {
            refresh.setBackgroundResource(selectable.resourceId);
        }
        refresh.setContentDescription(ui("storage.measure_usage"));
        refresh.setTooltipText(ui("storage.measure_usage"));
        refreshSlot.addView(refresh, new FrameLayout.LayoutParams(-1, -1));
        ProgressBar measuring = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        measuring.setContentDescription(ui("storage.measuring_usage"));
        measuring.setVisibility(View.GONE);
        refreshSlot.addView(measuring, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        refresh.setOnClickListener(view -> refreshVisibleStorage());
        measureStorage = () -> {
            int request = ++storageMeasurement;
            refresh.setVisibility(View.INVISIBLE);
            measuring.setVisibility(View.VISIBLE);
            loadStorage((usage, entries) -> {
                if (settingsScreen != page || request != storageMeasurement) return;
                content.removeAllViews();
                renderStorage(content, usage, entries.size(), page);
                String time = android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(usage.measuredAt));
                measurement.setText(ui("storage.updated_at", "time", time));
                measuring.setVisibility(View.GONE);
                refresh.setVisibility(View.VISIBLE);
            });
        };
        refreshVisibleStorage();
    }

    private void showClearActivityHistory() {
        sessionStore.loadHistory(data -> {
            if (destroyed || isFinishing()) return;
            if (!data.success) {
                storageMessage(ui("storage.history_error"));
                return;
            }
            showHistoryOptions(data);
        });
    }

    private void showHistoryOptions(PlaybackSessionStore.History data) {
        LinearLayout content = form();
        long now = System.currentTimeMillis();
        int[] hours = {0, 1, 24, 168, 720};
        Spinner range = selection(content, ui("storage.range"), java.util.Arrays.asList(
                ui("storage.anytime"), ui("storage.hour"), ui("storage.day"),
                ui("storage.week"), ui("storage.month")), 0);
        String[] labels = {ui("home.recent"), ui("storage.positions"),
                ui("storage.history_telegram"), ui("storage.telegram_positions"), ui("home.recent_tasks")};
        android.widget.CheckBox all = historyCheck(content);
        all.setText(ui("storage.select_all"));
        android.widget.CheckBox[] rows = new android.widget.CheckBox[labels.length];
        for (int i = 0; i < rows.length; i++) rows[i] = historyCheck(content);
        TextView note = new TextView(this);
        content.addView(note);
        AlertDialog dialog = sheet(ui("storage.clear_history"), content)
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("storage.clear_history_action"), null).create();
        PlayerAppearance.showDialog(dialog, settings);
        Button clear = dialog.getButton(AlertDialog.BUTTON_POSITIVE);

        class Options {
            long since;
            void refresh() {
                int duration = hours[range.getSelectedItemPosition()];
                since = duration == 0 ? 0 : now - duration * 3600000L;
                int[] counts = java.util.Arrays.copyOf(data.counts(since), rows.length);
                counts[4] = new TaskSelection(since).size();
                int total = 0;
                int chosen = 0;
                for (int i = 0; i < rows.length; i++) {
                    rows[i].setText(ui("storage.history_count", "label", labels[i],
                            "count", String.valueOf(counts[i])));
                    rows[i].setEnabled(counts[i] > 0);
                    if (counts[i] == 0) rows[i].setChecked(false);
                    total += counts[i];
                    if (rows[i].isChecked()) chosen += counts[i];
                }
                all.setEnabled(total > 0);
                all.setChecked(total > 0 && total == chosen);
                clear.setEnabled(chosen > 0);
                clear.setAlpha(chosen > 0 ? 1f : 0.4f);
                clear.setText(PlayerAppearance.dangerLabel(MainActivity.this,
                        ui("storage.delete_count", "count", String.valueOf(chosen))));
                String preserved = ui("storage.history_preserved");
                note.setText(since == 0 ? preserved : ui("storage.history_note",
                        "preserved", preserved, "undated", ui("storage.undated")));
            }
        }
        Options options = new Options();
        all.setOnClickListener(v -> {
            for (android.widget.CheckBox row : rows) row.setChecked(row.isEnabled() && all.isChecked());
            options.refresh();
        });
        for (android.widget.CheckBox row : rows) row.setOnClickListener(v -> options.refresh());
        watchSettingsSelection(options::refresh, range);
        options.refresh();
        clear.setOnClickListener(v -> {
            boolean[] selected = new boolean[rows.length];
            for (int i = 0; i < rows.length; i++) selected[i] = rows[i].isChecked();
            TaskSelection tasks = new TaskSelection(options.since);
            Runnable delete = () -> {
                if (selected[4]) tasks.clear();
                clearPlaybackHistory(dialog, data, options.since, selected);
            };
            if (selected[4]) confirmTasks(delete);
            else delete.run();
        });
    }

    private void clearPlaybackHistory(AlertDialog dialog, PlaybackSessionStore.History data,
                                      long since, boolean[] selected) {
        if (selected[1] && currentVideo != null &&
                sessionStore.includesPosition(data, currentVideo, since)) {
            work.playbackHistoryCleared = true;
        }
        dialog.dismiss();
        sessionStore.clearSelected(data, since, selected, success -> {
            if (destroyed) return;
            updateResumeVideo();
            storageMessage(ui(success ? "storage.history_cleared" : "storage.history_partial"));
        });
    }

    private android.widget.CheckBox historyCheck(LinearLayout content) {
        android.widget.CheckBox row = new android.widget.CheckBox(this);
        row.setButtonTintList(PlayerAppearance.controlIconTint(this));
        row.setMinHeight(dp(48));
        content.addView(row);
        return row;
    }

    private void removeRecentHistory(Uri uri) {
        if (currentVideo != null && (uri == null || uri.equals(currentVideo))) {
            work.playbackHistoryCleared = true;
        }
        sessionStore.clearHistory(uri, success -> {
            if (destroyed) return;
            storageMessage(success
                    ? (uri == null ? ui("storage.history_cleared") : ui("storage.history_video_removed"))
                    : ui("storage.history_clear_failed"));
        });
        updateResumeVideo();
    }

    private void renderStorage(LinearLayout form, StorageUsage usage, int transcriptCount, View page) {
        settingsHeading(form, ui("storage.device"));
        if (usage.deviceTotal > 0) {
            long used = usage.deviceTotal - usage.deviceFree;
            settingsHeading(form, ui("storage.free", "size", storageSize(usage.deviceFree)));
            TextView deviceDetails = new TextView(this);
            deviceDetails.setText(ui("storage.used", "used", storageSize(used)).replace("{total}", storageSize(usage.deviceTotal)));
            form.addView(deviceDetails);
            storageBar(form, usage.deviceTotal, new long[]{used, usage.deviceFree},
                    new int[]{0xff527ff2, 0xff6c727f});
        } else {
            settingsHeading(form, ui("storage.unknown"));
        }
        TextView ram = new TextView(this);
        ram.setText(usage.availableRam >= 0 ? ui("storage.ram_available", "size", storageSize(usage.availableRam))
                : ui("storage.ram_unknown"));
        form.addView(ram);
        VideoSession.QwenRun run = session.lastQwenRun();
        if (run != null) {
            TextView qwen = new TextView(this);
            qwen.setText(getString(R.string.text_four_details, ui("task.last_qwen"), run.processor,
                    SavedVideosDialog.formatPosition(run.elapsedMs),
                    ui("task.sentence_count", "count", Integer.toString(run.cues))));
            form.addView(qwen);
        }
        settingsEntry(form, R.drawable.ic_control_info, ui("storage.open"), "Android", () -> {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                storageMessage(ui("storage.open_failed"));
            }
        });

        settingsHeading(form, ui("storage.measured_size", "size", storageSize(usage.total())));
        PlayerAppearance.IconRole[] roles = {PlayerAppearance.IconRole.VIDEO, PlayerAppearance.IconRole.TRANSCRIPT,
                PlayerAppearance.IconRole.MODEL, PlayerAppearance.IconRole.WARNING};
        int[] colors = new int[roles.length];
        for (int i = 0; i < roles.length; i++) colors[i] = roles[i].color(this);
        storageBar(form, usage.total(),
                new long[]{usage.videoBytes, usage.transcriptBytes, usage.modelBytes + usage.translationModelBytes,
                        usage.cacheBytes}, colors);
        storageEntry(form, R.drawable.ic_control_library, ui("player.saved"), ui("storage.video_count", "count", Integer.toString(usage.videos)) + " · ",
                usage.videoBytes, usage.total(), roles[0], () -> showSavedVideos(true));
        storageEntry(form, R.drawable.ic_control_captions, ui("transcript.title"), ui("storage.video_count", "count", Integer.toString(transcriptCount)) + " · ",
                usage.transcriptBytes, usage.total(), roles[1], this::showTranscriptStorage);
        storageEntry(form, R.drawable.ic_control_download, ui("storage.recognition_models"), "", usage.modelBytes,
                usage.total(), roles[2], () -> showModels(ModelTab.RECOGNITION, this::showStorage));
        storageEntry(form, R.drawable.ic_control_download, ui("models.offline_models"), "",
                usage.translationModelBytes, usage.total(), roles[2],
                () -> showModels(ModelTab.TRANSLATION, this::showStorage));
        Button clear = storageEntry(form, R.drawable.ic_control_info, ui("storage.cache_cleanup"), "",
                usage.cacheBytes, usage.total(), roles[3], () ->
                        new PlayerAppearance.DialogBuilder(this, settings)
                                .positiveRole(PlayerAppearance.ButtonRole.CONFIRM_DELETE)
                                .setTitle(ui("storage.clear_cache"))
                                .setMessage(ui("storage.cache_reclaim", "size", storageSize(usage.cacheBytes)))
                                .setNegativeButton(ui("common.cancel"), null)
                                .setPositiveButton(ui("storage.clear"), (dialog, which) -> clearStorageCache(page))
                                .show());
        clear.setEnabled(usage.cacheBytes > 0);
    }

    private void storageBar(LinearLayout form, long total, long[] sizes, int[] colors) {
        if (total <= 0) return;
        LinearLayout bar = row(form);
        bar.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(8)));
        for (int index = 0; index < sizes.length; index++) {
            if (sizes[index] == 0) continue;
            View segment = new View(this);
            segment.setBackgroundColor(colors[index]);
            bar.addView(segment, new LinearLayout.LayoutParams(0, -1, sizes[index] / (float) total));
        }
    }

    private Button storageEntry(LinearLayout form, int icon, String title, String prefix,
                                long bytes, long total, PlayerAppearance.IconRole role, Runnable open) {
        double share = total == 0 ? 0 : bytes / (double) total;
        java.text.NumberFormat percent = java.text.NumberFormat.getPercentInstance();
        percent.setMaximumFractionDigits(1);
        String ratio = share > 0 && share < 0.001 ? "<" + percent.format(0.001) : percent.format(share);
        Button button = settingsEntry(form, icon, title,
                prefix + storageSize(bytes) + " · " + ratio, open);
        PlayerAppearance.setLeadingIcon(button, icon, role.tint(this), 0);
        return button;
    }

    private void clearStorageCache(View page) {
        if (session.busy) {
            storageMessage(ui("storage.wait_active_task"));
            return;
        }
        storageIo.execute(() -> {
            long freed = session.transcriptCacheBytes(true);
            runOnUiThread(() -> {
                if (destroyed) return;
                storageMessage(freed > 0 ? ui("storage.freed", "size", storageSize(freed))
                        : ui("storage.nothing_freed"));
                if (settingsScreen == page) refreshVisibleStorage();
            });
        });
    }

    private void showTranscriptStorage() {
        LinearLayout form = form();
        View page = settingsPage(ui("transcript.title"), form, true);
        settingsParent = this::showStorage;
        settingsHeading(form, ui("storage.reading"));
        sessionStore.inspect(entries -> {
            if (destroyed || settingsScreen != page) return;
            form.removeAllViews();
            settingsHeading(form, entries.isEmpty() ? ui("storage.empty_transcript") : ui("storage.largest_first"));
            for (PlaybackSessionStore.StoredTranscript entry : entries) {
                addStoredTranscriptRow(form, entry, page);
            }
        });
    }

    private void addStoredTranscriptRow(LinearLayout form, PlaybackSessionStore.StoredTranscript entry, View page) {
        LinearLayout line = row(form);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLayout = (LinearLayout.LayoutParams) line.getLayoutParams();
        rowLayout.topMargin = form.getChildCount() > 1 ? dp(8) : 0;
        line.setLayoutParams(rowLayout);

        LinearLayout item = row(line);
        item.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setMinimumHeight(dp(64));
        PlayerAppearance.styleControlSurface(item, settings.hasRaisedControls());
        item.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
        item.setOnClickListener(v -> showStoredTranscript(entry.snapshot));
        item.setFocusable(true);

        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageResource(R.drawable.ic_control_captions);
        icon.setImageTintList(PlayerAppearance.IconRole.TRANSCRIPT.tint(this));
        item.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));

        LinearLayout labels = column();
        LinearLayout.LayoutParams labelLayout = new LinearLayout.LayoutParams(0, -2, 1);
        labelLayout.setMarginStart(dp(8));
        item.addView(labels, labelLayout);
        TextView name = new TextView(this);
        name.setText(entry.snapshot.name);
        name.setTextSize(settings.textSize(14));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        labels.addView(name, new LinearLayout.LayoutParams(-1, -2));

        String summaryText = storageSize(entry.bytes) + " · " + ui(entry.translated
                ? "stored.has_translation" : "stored.has_transcript");
        TextView summary = new TextView(this);
        summary.setText(summaryText);
        summary.setTextSize(settings.textSize(13));
        summary.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorSecondary));
        summary.setSingleLine(true);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(summary, new LinearLayout.LayoutParams(-1, -2));
        labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        item.setContentDescription(entry.snapshot.name + "\n" + summaryText);
        item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(@NonNull View host,
                    @NonNull android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });

        Button more = compactButton(line, "⋮", () -> showTranscriptActions(entry, page));
        PlayerAppearance.styleButton(more, PlayerAppearance.ButtonRole.UTILITY, settings);
        LinearLayout.LayoutParams moreLayout = new LinearLayout.LayoutParams(dp(48), -2);
        moreLayout.setMarginStart(dp(8));
        more.setLayoutParams(moreLayout);
        more.setContentDescription(ui("stored.actions", "name", entry.snapshot.name));

    }

    private void showStoredTranscript(PlaybackSessionStore.Snapshot snapshot) {
        LinearLayout controls = form();
        LinearLayout page = settingsPage(ui("transcript.title"), controls, true, false);
        settingsParent = this::showTranscriptStorage;
        settingsHeading(controls, snapshot.name);
        TextView summary = new TextView(this);
        controls.addView(summary);
        Spinner mode = new Spinner(this);
        mode.setPopupBackgroundDrawable(PlayerAppearance.popupBackground(this));
        String[] modes = {ui("stored.bilingual"), ui("transcript.label"), ui("transcript.translated")};
        ArrayAdapter<String> modesAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, modes);
        modesAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mode.setAdapter(modesAdapter);
        mode.setContentDescription(ui("transcript.view_mode"));
        controls.addView(mode);
        android.widget.CheckBox missing = new android.widget.CheckBox(this);
        missing.setText(ui("transcript.missing"));
        missing.setButtonTintList(PlayerAppearance.controlIconTint(this));
        controls.addView(missing);
        ListView list = new ListView(this);
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView empty = new TextView(this);
        empty.setPadding(dp(12), dp(12), dp(12), dp(12));
        empty.setText(ui("transcript.no_missing"));
        page.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        list.setEmptyView(empty);
        StoredCueAdapter adapter = new StoredCueAdapter(snapshot, summary, mode, missing);
        list.setAdapter(adapter);
        mode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                adapter.notifyDataSetChanged();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        missing.setOnCheckedChangeListener((button, checked) -> adapter.refresh());
        adapter.refresh();
    }

    private final class StoredCueAdapter extends BaseAdapter {
        private PlaybackSessionStore.Snapshot snapshot;
        private final TextView summary;
        private final Spinner mode;
        private final android.widget.CheckBox missing;
        private final List<Integer> indexes = new ArrayList<>();
        private final java.util.Set<Integer> expanded = new java.util.HashSet<>();

        StoredCueAdapter(PlaybackSessionStore.Snapshot snapshot, TextView summary, Spinner mode,
                         android.widget.CheckBox missing) {
            this.snapshot = snapshot;
            this.summary = summary;
            this.mode = mode;
            this.missing = missing;
        }

        void refresh() {
            indexes.clear();
            int translated = 0;
            for (int i = 0; i < snapshot.cues.size(); i++) {
                boolean hasTranslation = snapshot.cues.get(i).hasTranslation();
                if (hasTranslation) translated++;
                if (!missing.isChecked() || !hasTranslation) indexes.add(i);
            }
            String count = ui("stored.translated_count", "progress", translated + "/" + snapshot.cues.size());
            summary.setText(snapshot.target == null ? count
                    : getString(R.string.text_detail, count, languageName(snapshot.target)));
            notifyDataSetChanged();
        }

        @Override public int getCount() { return indexes.size(); }
        @Override public TranscriptCue getItem(int position) { return snapshot.cues.get(indexes.get(position)); }
        @Override public long getItemId(int position) { return indexes.get(position); }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            LinearLayout line = (LinearLayout) recycled;
            if (line == null) {
                line = new LinearLayout(MainActivity.this);
                line.setGravity(Gravity.CENTER_VERTICAL);
                line.setPadding(dp(12), dp(8), dp(12), dp(8));
                LinearLayout body = column();
                for (int i = 0; i < 3; i++) {
                    TextView preview = new TextView(MainActivity.this);
                    preview.setTextSize(settings.textSize(14));
                    preview.setSingleLine(true);
                    preview.setEllipsize(TextUtils.TruncateAt.END);
                    body.addView(preview, new LinearLayout.LayoutParams(-1, -2));
                }
                line.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
                compactButton(line, ui("common.edit"), null);
            }
            TranscriptCue cue = getItem(position);
            String time = TranscriptParser.formatTime(cue.startMs);
            LinearLayout body = (LinearLayout) line.getChildAt(0);
            TextView timestamp = (TextView) body.getChildAt(0);
            TextView original = (TextView) body.getChildAt(1);
            TextView translation = (TextView) body.getChildAt(2);
            int selectedMode = mode.getSelectedItemPosition();
            timestamp.setText(cue.translationNeedsReview ? time + " · " + ui("review.needs_review") : time);
            int index = indexes.get(position);
            boolean showFullText = expanded.contains(index);
            for (TextView preview : Arrays.asList(original, translation)) {
                preview.setSingleLine(!showFullText);
                preview.setMaxLines(showFullText ? Integer.MAX_VALUE : 1);
                preview.setEllipsize(showFullText ? null : TextUtils.TruncateAt.END);
            }
            body.setOnClickListener(v -> {
                if (showFullText) expanded.remove(index);
                else expanded.add(index);
                notifyDataSetChanged();
            });
            androidx.core.view.ViewCompat.replaceAccessibilityAction(body,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                    showFullText ? ui("stored.collapse_sentence") : ui("stored.expand_sentence"),
                    (v, arguments) -> v.performClick());
            original.setText(cue.sourceText);
            original.setVisibility(selectedMode == 2 ? View.GONE : View.VISIBLE);
            translation.setText(cue.hasTranslation() ? cue.targetText : ui("transcript.none"));
            translation.setVisibility(selectedMode == 1 ? View.GONE : View.VISIBLE);
            Button edit = (Button) line.getChildAt(1);
            edit.setContentDescription(ui("transcript.edit_at", "time", time));
            edit.setOnClickListener(v -> editStoredCue(this, index));
            return line;
        }
    }

    private void editStoredCue(StoredCueAdapter adapter, int index) {
        PlaybackSessionStore.Snapshot snapshot = adapter.snapshot;
        TranscriptCue cue = snapshot.cues.get(index);
        LinearLayout fields = form();
        EditText original = new EditText(this);
        addLabel(fields, ui("player.original_audio"));
        original.setHint(ui("player.original_audio"));
        original.setText(cue.sourceText);
        fields.addView(original);
        EditText translation = new EditText(this);
        String target = snapshot.target == null ? settings.targetLanguage : snapshot.target;
        addLabel(fields, ui("transcript.translated") + " · " + languageName(target));
        translation.setHint(ui("transcript.import_translation"));
        String previousTranslation = cue.targetText == null ? "" : cue.targetText;
        translation.setText(previousTranslation);
        fields.addView(translation);

        AlertDialog dialog = sheet(ui("transcript.edit_at", "time", TranscriptParser.formatTime(cue.startMs)), fields)
                .setNegativeButton(ui("common.cancel"), null).setNeutralButton(ui("common.hide_keyboard"), null)
                .setPositiveButton(ui("common.save"), null).create();
        boolean[] usingOriginal = {false};
        if (!cue.hasTranslation()) {
            compactButton(fields, ui("transcript.use_original"), () -> {
                translation.setText(original.getText().toString().trim());
                usingOriginal[0] = true;
            });
        }
        dialog.setCancelable(false);
        showSentenceEditor(dialog);
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable commit = () -> {
            if (!save.isEnabled()) return;
            String source = original.getText().toString();
            String translated = translation.getText().toString();
            if (source.trim().isEmpty()) {
                original.setError(ui("stored.enter_original"));
                return;
            }
            boolean sourceChanged = !source.equals(cue.sourceText);
            boolean translationChanged = !translated.equals(previousTranslation);
            if (!sourceChanged && !translationChanged) {
                dialog.dismiss();
                return;
            }
            if (work.transcriptMutation() != null || (snapshot.uri.equals(session.videoUri()) && session.busy)) {
                storageMessage(ui("stored.in_use"));
                return;
            }
            TranscriptCue edited = cue.copy();
            if (sourceChanged) {
                edited.sourceText = source.trim();
                edited.wordStarts = null;
                edited.sourceEdited = true;
            }
            if (translationChanged) {
                String text = translated.trim();
                edited.setTranslation(text, text.isEmpty() ? TranscriptCue.TranslationOrigin.AUTOMATIC
                        : usingOriginal[0] && text.equals(edited.sourceText)
                                ? TranscriptCue.TranslationOrigin.ORIGINAL : TranscriptCue.TranslationOrigin.MANUAL);
            } else {
                edited.syncTranslationAfterSourceEdit();
            }
            save.setEnabled(false);
            work.editTranscriptCue(snapshot, index, edited, target, updated -> {
                if (destroyed) return;
                save.setEnabled(true);
                if (updated == null) {
                    storageMessage(ui("storage.save_subtitles_failed"));
                    return;
                }
                adapter.snapshot = updated;
                adapter.refresh();
                updateResumeVideo();
                dialog.dismiss();
                storageMessage(ui("player.subtitles_saved"));
            });
        };
        Runnable close = () -> {
            if (!save.isEnabled()) return;
            if (cue.sourceText.contentEquals(original.getText())
                    && previousTranslation.contentEquals(translation.getText())) {
                dialog.dismiss();
                return;
            }
            new PlayerAppearance.DialogBuilder(this, settings)
                    .setTitle(ui("transcript.save_changes_confirm"))
                    .setPositiveButton(ui("transcript.save_changes"), (confirm, which) -> commit.run())
                    .setNegativeButton(ui("common.discard"), (confirm, which) -> dialog.dismiss())
                    .setNeutralButton(ui("common.keep_editing"), null)
                    .show();
        };
        save.setOnClickListener(v -> commit.run());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> close.run());
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, close::run);
        } else {
            registerLegacyEditorBack(dialog, close);
        }
    }

    @android.annotation.SuppressLint("GestureBackNavigation")
    private static void registerLegacyEditorBack(AlertDialog dialog, Runnable close) {
        dialog.setOnKeyListener((window, key, event) -> {
            if (key != android.view.KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == android.view.KeyEvent.ACTION_UP && !event.isCanceled()) close.run();
            return true;
        });
    }

    private boolean transcriptTaskRunning(Uri uri) {
        return uri.equals(session.videoUri()) && (session.busy
                || improvementRunning(false) || improvementRunning(true));
    }

    private boolean transcriptDeletionBlocked(Uri uri) {
        if (work.transcriptMutation() != null) {
            storageMessage(ui("storage.transcript_updating"));
            return true;
        }
        if (transcriptTaskRunning(uri)) {
            storageMessage(ui("storage.video_task_running"));
            return true;
        }
        return false;
    }

    private void showTranscriptActions(PlaybackSessionStore.StoredTranscript entry, View page) {
        List<CharSequence> labels = new ArrayList<>();
        labels.add(ui("common.export_file"));
        labels.add(ui("common.share"));
        String removeAll = ui(entry.translated ? "stored.delete_all" : "stored.delete_transcript");
        if (entry.translated) labels.add(PlayerAppearance.dangerLabel(this, ui("transcript.delete_translation")));
        labels.add(PlayerAppearance.dangerLabel(this, removeAll));
        new PlayerAppearance.DialogBuilder(this, settings).setTitle(entry.snapshot.name)
                .setItems(labels.toArray(new CharSequence[0]), (dialog, index) -> {
                    if (index < 2) {
                        sessionStore.loadStoredTranscript(entry.snapshot, snapshot -> {
                            if (destroyed || settingsScreen != page) return;
                            if (snapshot == null || snapshot.cues.isEmpty()) {
                                storageMessage(ui("stored.not_found"));
                                return;
                            }
                            showTranscriptExportOptions(snapshot, index == 1);
                        });
                    } else {
                        if (transcriptDeletionBlocked(entry.snapshot.uri)) return;
                        boolean translationOnly = entry.translated && index == 2;
                        confirmTranscriptRemoval(entry, translationOnly,
                                translationOnly ? ui("transcript.delete_translation") : removeAll, page);
                    }
                })
                .setNegativeButton(ui("common.close"), null).show();
    }

    private void showTranscriptExportOptions(PlaybackSessionStore.Snapshot snapshot, boolean share) {
        showTranscriptExportOptions(snapshot.name, snapshot.cues, share);
    }

    private void showTranscriptExportOptions(String videoName, List<TranscriptCue> cues, boolean share) {
        String action = ui(share ? "common.share" : "common.export_file");
        int missing = 0;
        for (TranscriptCue cue : cues) {
            if (!cue.hasTranslation()) missing++;
        }
        boolean translated = missing < cues.size();
        LinearLayout options = form();
        Spinner content = selection(options, ui("stored.content"), translated
                ? java.util.Arrays.asList(ui("stored.original_transcript"), ui("transcript.translated"), ui("stored.bilingual"))
                : java.util.Collections.singletonList(ui("stored.original_transcript")), translated ? 2 : 0);
        Spinner format = selection(options, ui("stored.format"),
                java.util.Arrays.asList("TXT", "SRT"), 0);
        if (translated && missing > 0) {
            settingsHeading(options, ui("stored.missing_count", "count", Integer.toString(missing)));
        }
        showSheet(sheet(action, options).setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(action, (dialog, which) -> prepareTranscriptExport(videoName, cues,
                        TranscriptExport.Content.values()[content.getSelectedItemPosition()],
                        TranscriptExport.Format.values()[format.getSelectedItemPosition()], share)));
    }

    private void prepareTranscriptExport(String videoName, List<TranscriptCue> cues,
                                         TranscriptExport.Content content,
                                         TranscriptExport.Format format, boolean share) {
        storageIo.execute(() -> {
            try {
                File file = TranscriptExport.stage(getCacheDir(), videoName, cues, content, format);
                main.post(() -> {
                    if (destroyed) return;
                    try {
                        if (share) {
                            Uri uri = androidx.core.content.FileProvider.getUriForFile(this,
                                    getPackageName() + ".transcript-exports", file);
                            Intent send = new Intent(Intent.ACTION_SEND).setType(format.mimeType)
                                    .putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            send.setClipData(android.content.ClipData.newRawUri(file.getName(), uri));
                            startActivity(Intent.createChooser(send, ui("stored.share")));
                        } else {
                            openTranscriptDestination(file, format.mimeType);
                        }
                    } catch (RuntimeException error) {
                        if (!share) pendingTranscriptExport = null;
                        storageMessage(share ? ui("stored.share_failed") : ui("common.save_picker_failed"));
                    }
                });
            } catch (java.io.IOException | RuntimeException error) {
                main.post(() -> {
                    if (!destroyed) storageMessage(ui("stored.create_file_failed"));
                });
            }
        });
    }

    private void openTranscriptDestination(File file, String mimeType) {
        File batch = file.getParentFile();
        if (batch == null) {
            storageMessage(ui("stored.export_missing"));
            return;
        }
        pendingTranscriptExport = batch.getName() + "/" + file.getName();
        try {
            transcriptExporter.launch(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(mimeType)
                    .putExtra(Intent.EXTRA_TITLE, file.getName()));
        } catch (RuntimeException error) {
            finishTranscriptExport(null);
            throw error;
        }
    }

    private void finishTranscriptExport(Uri destination) {
        String relativePath = pendingTranscriptExport;
        pendingTranscriptExport = null;
        if (relativePath == null) {
            if (destination != null) storageMessage(ui("stored.export_missing"));
            return;
        }
        storageIo.execute(() -> {
            File file = new File(TranscriptExport.directory(getCacheDir()), relativePath);
            try {
                if (destination == null) return;
                try (java.io.OutputStream output = getContentResolver().openOutputStream(destination, "wt")) {
                    if (output == null) throw new java.io.IOException("Document stream unavailable");
                    java.nio.file.Files.copy(file.toPath(), output);
                }
                main.post(() -> {
                    if (!destroyed) storageMessage(ui("stored.exported"));
                });
            } catch (java.io.IOException | RuntimeException error) {
                main.post(() -> {
                    if (!destroyed) storageMessage(ui("storage.save_transcript_failed"));
                });
            } finally {
                try {
                    java.nio.file.Path export = file.toPath();
                    java.nio.file.Files.deleteIfExists(export);
                    java.nio.file.Path batch = export.getParent();
                    if (batch != null) java.nio.file.Files.deleteIfExists(batch);
                } catch (java.io.IOException | SecurityException error) {
                    android.util.Log.w("MainActivity", "Could not clean up temporary transcript export");
                }
            }
        });
    }

    private void confirmTranscriptRemoval(PlaybackSessionStore.StoredTranscript entry, boolean translationOnly,
                                          String action, View page) {
        long estimate = translationOnly ? entry.snapshot.cues.stream().mapToLong(cue ->
                org.json.JSONObject.quote(cue.targetText).getBytes(java.nio.charset.StandardCharsets.UTF_8).length - 2
        ).sum() + entry.sentenceTranslationBytes : entry.bytes;
        String message = entry.snapshot.name + "\n" + ui("models.reclaim_size", "size", storageSize(estimate))
                + (translationOnly ? "\n" + ui("stored.keep_original") : "");
        showTranscriptRemovalConfirmation(entry, translationOnly, action, message, "stored.deleted", () -> {
            if (settingsScreen == page) showTranscriptStorage();
        });
    }

    private void showTranscriptRemovalConfirmation(PlaybackSessionStore.StoredTranscript entry,
                                                   boolean translationOnly, String action, String message,
                                                   String successKey, Runnable refresh) {
        new PlayerAppearance.DialogBuilder(this, settings)
                .positiveRole(PlayerAppearance.ButtonRole.CONFIRM_DELETE)
                .setTitle(ui("stored.delete_confirm_title", "action", action))
                .setMessage(message)
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.delete"), (dialog, which) -> {
                    Uri uri = entry.snapshot.uri;
                    if (transcriptDeletionBlocked(uri)) return;
                    work.removeTranscript(entry, translationOnly, settings.sourceLanguage, updated -> {
                        if (destroyed) return;
                        updateResumeVideo();
                        storageMessage(ui(updated == null ? "stored.delete_failed" : successKey));
                        refresh.run();
                    });
                }).show();
    }

    private void storageMessage(String message) {
        android.widget.Toast.makeText(this, displayFailure(message), android.widget.Toast.LENGTH_SHORT).show();
    }

    private String effectiveVoice(String language, boolean translated) {
        if (language == null || "auto".equals(language)) return "";
        String code = Locale.forLanguageTag(language).getLanguage();
        String override = session.voices.get(voiceOverrideKey(code, translated));
        return override == null ? AppSettings.voice(this, code) : override;
    }

    private static String voiceOverrideKey(String code, boolean translated) {
        return (translated ? "translation." : "original.") + code;
    }

    private String modelVoiceLanguage;
    private CueSpeech modelVoicePreview;

    private String voiceDescription(String language, boolean translated) {
        return describeVoice(language, effectiveVoice(language, translated));
    }

    private String describeVoice(String language, String selected) {
        for (android.speech.tts.Voice voice : speech.voices(language)) {
            if (voice.getName().equals(selected)) return voiceLabel(voice);
        }
        return ui("common.auto");
    }

    private String voiceLabel(android.speech.tts.Voice voice) {
        return voice.getLocale().getDisplayName() + " · " + voice.getName()
                + " · " + ui(voice.isNetworkConnectionRequired() ? "voice.requires_network" : "voice.offline_label");
    }

    private String transcriptOriginLabel() {
        String origin = session.transcriptOrigin();
        if (origin == null) return ui("transcript.origin_unknown");
        if (VideoSession.IMPORTED_SUBTITLES.equals(origin)) return ui("transcript.origin_imported");
        String name = VoskModelStore.transcriptModelName(origin);
        String model = VoskModelStore.transcriptModelFamily(name);
        return ui("transcript.origin_model", "model", model, "origin", name);
    }

    private void showVideoProcessing() {
        LinearLayout controls = form();
        String source = session.sourceLanguage;
        String target = session.targetLanguage == null ? settings.targetLanguage : session.targetLanguage;
        AlertDialog dialog = sheet(ui("player.processing"), controls).setNegativeButton(ui("common.close"), null).create();
        processingLabel(controls, ui("player.processing_vosk"));
        if (!session.completedCues().isEmpty()) processingLabel(controls, transcriptOriginLabel());
        if (!session.tracks.isEmpty()) {
            compactButton(controls, session.cues.isEmpty() ? ui("transcript.create") : ui("transcript.retry_recognition"), () -> {
                dialog.dismiss();
                chooseTrack(true);
            }).setEnabled(!session.busy);
        }
        processingLabel(controls, ui("player.processing_translation"));
        if (!session.cues.isEmpty()) {
            compactButton(controls, ui(session.targetLanguage == null ? "transcript.translate" : "transcript.retranslate"), () -> {
                dialog.dismiss();
                chooseTranslationLanguage();
            }).setEnabled(!session.busy);
            if (session.hasTranslationToRetry()) {
                compactButton(controls, ui("transcript.continue_translation"), () -> {
                    dialog.dismiss();
                    retryMissingTranslations();
                }).setEnabled(!session.busy);
            }
            compactButton(controls, ui("transcript.improve_original"), () -> {
                dialog.dismiss();
                openImprovement(false);
            }).setEnabled(!session.busy);
            if (session.cues.stream().anyMatch(TranscriptCue::hasTranslation)) {
                compactButton(controls, ui("transcript.improve_translation"), () -> {
                    dialog.dismiss();
                    openImprovement(true);
                }).setEnabled(!session.busy);
            }
        }
        if (session.targetLanguage != null) {
            compactButton(controls, ui("player.change_translation"), () -> {
                dialog.dismiss();
                chooseTranslationLanguage();
            }).setEnabled(!session.busy);
        }
        compactButton(controls, ui("player.import_subtitles"), () -> {
            dialog.dismiss();
            pick(subtitlePicker, "*/*");
        }).setEnabled(!session.busy);
        if (!session.tracks.isEmpty() && !session.cues.isEmpty()) {
            compactButton(controls, ui("player.regenerate"), () -> {
                dialog.dismiss();
                chooseTrack();
            }).setEnabled(!session.busy);
        }
        if (source != null && !"auto".equals(source)) {
            processingLabel(controls, voiceDescription(source, false));
            compactButton(controls, ui("settings.source_voice", "language", languageName(source)), () -> {
                dialog.dismiss();
                chooseVoice(source, true, false);
            });
        }
        processingLabel(controls, voiceDescription(target, true));
        compactButton(controls, ui("settings.target_voice", "language", languageName(target)), () -> {
            dialog.dismiss();
            chooseVoice(target, true, true);
        });
        showSheet(dialog);
    }

    TextView processingLabel(LinearLayout form, String label) {
        TextView view = new TextView(this);
        view.setTextSize(settings.textSize(14));
        view.setText(label);
        form.addView(view);
        return view;
    }

    private void chooseVoice(String language, boolean videoOnly, boolean translated) {
        LinearLayout controls = form();
        List<String> codes = videoOnly ? java.util.Collections.singletonList(language) : targetLanguages();
        Spinner languagePicker = null;
        if (!videoOnly) {
            processingLabel(controls, ui("settings.language"));
            languagePicker = languages(controls, ui("voice.language"), codes, language);
        }
        Spinner languages = languagePicker;
        java.util.function.Supplier<String> selectedCode = () -> Locale.forLanguageTag(
                codes.get(languages == null ? 0 : Math.max(0, languages.getSelectedItemPosition()))).getLanguage();
        processingLabel(controls, ui("models.voices"));
        LinearLayout voiceOptions = column();
        controls.addView(voiceOptions);
        TextView availability = processingLabel(controls, "");
        TextView status = processingLabel(controls, "");
        CueSpeech preview = new CueSpeech(this, status::setText);
        Button systemSettings = compactButton(controls, ui("settings.open_voice"), () -> {
            preview.stop();
            try {
                startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            }
        });
        class VoiceChoices {
            private final List<String> names = new ArrayList<>();
            private Spinner picker;
            private String pickerLanguage;

            String selectedVoice() {
                String code = selectedCode.get();
                if (!code.equals(pickerLanguage)) refresh();
                int position = picker.getSelectedItemPosition();
                if (position >= 0 && position < names.size()) return names.get(position);
                return videoOnly ? session.voices.get(voiceOverrideKey(code, translated))
                        : AppSettings.voice(MainActivity.this, code);
            }

            void refresh() {
                String code = selectedCode.get();
                CueSpeech catalog = !videoOnly && modelVoicePreview != null ? modelVoicePreview : speech;
                List<android.speech.tts.Voice> voices = catalog.voices(code);
                preview.stop();
                status.setText("");
                names.clear();
                List<String> labels = new ArrayList<>();
                if (videoOnly) {
                    names.add(null);
                    labels.add(ui("settings.voice_use_default") + " · " + describeVoice(code, AppSettings.voice(MainActivity.this, code)));
                }
                names.add("");
                labels.add(ui("voice.follow_preference"));
                for (android.speech.tts.Voice voice : voices) {
                    names.add(voice.getName());
                    labels.add(voiceLabel(voice));
                }
                String saved = videoOnly ? session.voices.get(voiceOverrideKey(code, translated))
                        : AppSettings.voice(MainActivity.this, code);
                int selected = names.indexOf(saved);
                voiceOptions.removeAllViews();
                picker = selection(voiceOptions, ui("voice.selection"), labels, selected >= 0 ? selected : names.indexOf(""));
                pickerLanguage = code;
                availability.setText(voices.isEmpty() ? ui("voice.unavailable") : "");
                availability.setVisibility(voices.isEmpty() ? View.VISIBLE : View.GONE);
                systemSettings.setVisibility(videoOnly ? availability.getVisibility() : View.GONE);
            }
        }
        VoiceChoices choices = new VoiceChoices();
        choices.refresh();
        if (languages != null) languages.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                choices.refresh();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        compactButton(controls, ui("settings.preview"), () -> {
            String code = selectedCode.get();
            String selected = choices.selectedVoice();
            status.setText("");
            preview.preview(voiceSample(code), code, settings.dubbingVolume / 100f,
                    selected == null ? AppSettings.voice(this, code) : selected);
        });
        AlertDialog dialog = sheet(videoOnly ? ui("voice.selection_for_language", "language", languageName(language)) : ui("voice.choose"), controls)
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.save"), (ignored, which) -> {
                    String code = selectedCode.get();
                    String selected = choices.selectedVoice();
                    String key = voiceOverrideKey(code, translated);
                    if (!videoOnly) {
                        AppSettings.saveVoice(this, code, selected);
                        modelVoiceLanguage = code;
                        renderModels();
                    }
                    else if (selected == null) session.voices.remove(key);
                    else session.voices.put(key, selected);
                }).create();
        dialog.setOnDismissListener(ignored -> preview.close());
        showSheet(dialog);
    }

    private static String voiceSample(String language) {
        switch (language) {
            case "vi": return "Đây là giọng đọc mẫu của AI Player.";
            case "ja": return "これは音声のサンプルです。";
            case "ko": return "이것은 음성 샘플입니다.";
            case "zh": return "这是语音示例。";
            case "en": return "This is a sample of the selected voice.";
            default: return Locale.forLanguageTag(language).getDisplayLanguage(Locale.forLanguageTag(language));
        }
    }

    void showTelegramModels(boolean recognition, Runnable resume) {
        showModels(recognition ? ModelTab.RECOGNITION : ModelTab.TRANSLATION, () -> {
            closeSettings();
            resume.run();
        });
    }

    private void showModels() {
        showModels(ModelTab.DEFAULTS, null);
    }

    private void showModels(ModelTab initialTab, Runnable parent) {
        LinearLayout controls = form();
        LinearLayout page = settingsPage(ui("settings.models"), controls, true, false);
        settingsParent = parent;
        modelVoiceLanguage = Locale.forLanguageTag(settings.targetLanguage).getLanguage();

        RadioGroup tabs = new RadioGroup(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        PlayerAppearance.spaceControls(tabs);
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(true);
        tabScroll.setScrollbarFadingEnabled(false);
        tabScroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
        tabScroll.addView(tabs, new FrameLayout.LayoutParams(-2, -2));
        controls.addView(tabScroll, new LinearLayout.LayoutParams(-1, -2));
        android.widget.CheckBox wifiOnly = new android.widget.CheckBox(this);
        wifiOnly.setText(ui("models.wifi_only"));
        wifiOnly.setChecked(work.models.downloads.wifiOnly());
        wifiOnly.setOnCheckedChangeListener((button, checked) -> work.models.downloads.setWifiOnly(checked));
        LinearLayout.LayoutParams wifiLayout = new LinearLayout.LayoutParams(-1, -2);
        wifiLayout.topMargin = dp(PlayerAppearance.CONTROL_GAP_DP);
        controls.addView(wifiOnly, wifiLayout);
        int defaultsId = addModelTab(tabs, ui("models.defaults"));
        int recognitionId = addModelTab(tabs, ui("models.recognition"));
        int translationId = addModelTab(tabs, ui("models.offline"));
        int improvementId = addModelTab(tabs, ui("models.improvement"));
        int voiceId = addModelTab(tabs, ui("models.voices"));
        int initialTabId;
        switch (initialTab) {
            case DEFAULTS:
                initialTabId = defaultsId;
                break;
            case TRANSLATION:
                initialTabId = translationId;
                break;
            case IMPROVEMENT:
                initialTabId = improvementId;
                break;
            case VOICE:
                initialTabId = voiceId;
                break;
            default:
                initialTabId = recognitionId;
                break;
        }
        tabs.check(initialTabId);
        tabScroll.addOnLayoutChangeListener((view, left, top, right, bottom,
                                             oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft) {
                revealModelTab(tabs, tabs.getCheckedRadioButtonId());
            }
        });

        ScrollView scroll = new ScrollView(this);
        modelForm = form();
        scroll.addView(modelForm);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        modelTab = initialTab;

        tabs.setOnCheckedChangeListener((group, checkedId) -> {
            revealModelTab(group, checkedId);
            modelTab = checkedId == defaultsId ? ModelTab.DEFAULTS
                    : checkedId == recognitionId ? ModelTab.RECOGNITION
                    : checkedId == translationId ? ModelTab.TRANSLATION
                    : checkedId == improvementId ? ModelTab.IMPROVEMENT : ModelTab.VOICE;
            renderModels();
            scroll.scrollTo(0, 0);
        });
        renderModels();
    }

    private void revealModelTab(RadioGroup tabs, int checkedId) {
        View tab = tabs.findViewById(checkedId);
        if (tab != null) {
            tab.requestRectangleOnScreen(new Rect(0, 0, tab.getWidth(), tab.getHeight()));
        }
    }

    private int addModelTab(RadioGroup tabs, String label) {
        RadioButton tab = new RadioButton(this);
        tab.setId(View.generateViewId());
        tab.setText(label);
        tab.setButtonDrawable(null);
        tab.setGravity(Gravity.CENTER);
        PlayerAppearance.styleButton(tab, PlayerAppearance.ButtonRole.UTILITY, settings);
        tab.setSingleLine(true);
        tab.setPadding(dp(12), dp(8), dp(12), dp(8));
        tab.setMinHeight(dp(48));
        tabs.addView(tab, new RadioGroup.LayoutParams(-2, -2));
        return tab.getId();
    }

    private void refreshModelsAfterWork() {
        if (modelForm != null && modelSessionBusy != session.busy) {
            renderModels();
        }
    }

    private int modelRenderVersion;

    void renderModels() {
        if (modelForm == null || destroyed) return;
        OfflineModels models = work.models;
        modelSessionBusy = session.busy;
        int version = ++modelRenderVersion;
        String source = settings.sourceLanguage;
        if (modelTab == ModelTab.RECOGNITION) {
            LinearLayout targetForm = modelForm;
            Set<String> pendingAdded = new LinkedHashSet<>(models.recognition.keySet());
            pendingAdded.addAll(models.voskImportErrors.keySet());
            String request = models.downloads.model();
            if (request != null && request.startsWith("vosk:")) pendingAdded.add(request.substring(5));
            pendingAdded.removeIf(key -> !VoskModelStore.isAdded(key));
            storageIo.execute(() -> {
                java.util.Map<String, Long> sizes = new java.util.HashMap<>();
                for (String language : SOURCE_LANGUAGES) sizes.put(language, models.vosk.installedBytes(language));
                for (String model : VoskModelStore.largeModelKeys()) {
                    sizes.put(model, models.vosk.installedBytes(model));
                }
                Set<String> added = new LinkedHashSet<>(models.vosk.installedAddedModels());
                added.addAll(pendingAdded);
                for (String key : added) sizes.put(key, models.vosk.installedBytes(key));
                List<String> available = models.vosk.availableModelKeys(source);
                String defaultModel = available.isEmpty() ? null : available.get(0);
                runOnUiThread(() -> {
                    if (!destroyed && modelForm == targetForm && version == modelRenderVersion) {
                        resetModelRows(source);
                        renderRecognitionModels(models, source, defaultModel, sizes, added);
                    }
                });
            });
        } else {
            resetModelRows(source);
            if (modelTab == ModelTab.DEFAULTS) {
                new ModelDefaultsScreen(this, models).render(source, settings.targetLanguage, modelForm);
            } else if (modelTab == ModelTab.TRANSLATION) renderTranslationModels(models, source);
            else if (modelTab == ModelTab.IMPROVEMENT) renderImprovementModels(models);
            else renderModelVoiceSettings();
        }
    }

    OfflineModels offlineModels() { return work.models; }

    private boolean preferredModel(String id) {
        if (id == null || id.isEmpty()) return false;
        for (Task task : Task.values()) {
            if (id.equals(work.models.defaults.get(task))) return true;
        }
        return false;
    }

    private int modelRank(String id, boolean active, boolean ready) {
        return ModelListOrder.rank(active, preferredModel(id), ready);
    }

    private void modelHeader(String name, boolean enabled, Runnable add) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        if (name.equals("Vosk")) header.setPadding(0, dp(16), 0, 0);
        TextView title = createModelText(name, true);
        title.setPadding(dp(8), 0, dp(8), 0);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        iconButton(header, R.drawable.ic_control_add, ui("models.pack_title", "name", name), false, add)
                .setEnabled(enabled);
        modelForm.addView(header);
    }

    private void modelInfo(PlayerPopupMenu menu, LinearLayout row) {
        addModelMenuItem(menu, ui("models.info_action"), android.R.drawable.ic_menu_info_details,
                PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> row.getChildAt(0).performClick());
    }

    private ModelTab taskTab(Task task) {
        switch (task) {
            case DETECTION:
            case TRANSCRIPT:
            case TELEGRAM_ASR:
            case SPEECH: return ModelTab.RECOGNITION;
            case ORIGINAL:
            case TRANSLATED: return ModelTab.IMPROVEMENT;
            default: return ModelTab.TRANSLATION;
        }
    }

    private long modelBytes(String id) {
        WhisperModel detector = WhisperModel.from(id);
        if (detector != null) return detector.file(this).length();
        M2mModelStore translation = work.models.translationModel(id);
        if (translation != null) return translation.installedBytes();
        if (id.equals(ModelPreferences.GEMMA_IT)) return work.models.gemmaIt.file.length();
        if (id.equals(ModelPreferences.LIGHT) || id.equals(ModelPreferences.STANDARD))
            return work.models.contextModel(id.equals(ModelPreferences.LIGHT)).file.length();
        return work.models.vosk.installedBytes(id);
    }

    final class ModelPicker {
        private final Button trigger;
        private String selected;
        private Runnable onSelection;
        private final Task task;
        private final List<String> keys;
        private final String title;
        private Runnable manage;

        ModelPicker(LinearLayout parent, String label, Task task, List<String> keys, int initial) {
            this.task = task;
            this.keys = keys;
            this.title = label;
            TextView caption = new TextView(MainActivity.this);
            caption.setText(label);
            caption.setTextSize(settings.textSize(12));
            parent.addView(caption);
            trigger = compactButton(parent, "", this::showChoices);
            trigger.setTextSize(settings.textSize(16));
            setSelection(initial);
            manage = () -> {
                Runnable parentScreen = settingsParent;
                showModels(taskTab(task), () -> showModels(ModelTab.DEFAULTS, parentScreen));
            };
        }

        void manageFrom(AlertDialog owner, Runnable back) {
            manage = () -> {
                owner.dismiss();
                if (improvementList != null && improvementList.dialog.isShowing()) improvementList.dialog.dismiss();
                showModels(taskTab(task), () -> {
                    closeSettings();
                    back.run();
                });
            };
        }

        void setSelection(int index) {
            selected = keys.isEmpty() ? null : keys.get(index >= 0 && index < keys.size() ? index : 0);
            String label = selected == null ? ui("models.not_downloaded") : defaultLabel(selected);
            trigger.setText(label);
            trigger.setContentDescription(title + " · " + label);
        }

        String getSelectedItem() {
            return selected;
        }

        void setEnabled(boolean enabled) {
            trigger.setEnabled(enabled);
        }

        void onSelection(Runnable listener) {
            onSelection = listener;
        }

        private void showChoices() {
            LinearLayout list = form();
            AlertDialog dialog = sheet(title, list).setNegativeButton(ui("common.cancel"), null).create();
            String preferred = work.models.defaults.get(task);
            for (String key : new ArrayList<>(keys)) {
                ModelListRow row = new ModelListRow(MainActivity.this, settings, defaultLabel(key), "", key.equals(preferred));
                android.widget.RadioButton radio = new android.widget.RadioButton(MainActivity.this);
                radio.setChecked(key.equals(getSelectedItem()));
                radio.setClickable(false);
                radio.setFocusable(false);
                row.addView(radio);
                row.setOnClickListener(view -> {
                    int index = keys.indexOf(key);
                    dialog.dismiss();
                    if (index < 0) return;
                    setSelection(index);
                    if (onSelection != null) onSelection.run();
                });
                list.addView(row);
                if (!key.isEmpty()) storageIo.execute(() -> {
                    long size = modelBytes(key);
                    if (size > 0) runOnUiThread(() -> {
                        if (!destroyed && dialog.isShowing()) {
                            row.description.setText(storageSize(size));
                            row.description.setVisibility(View.VISIBLE);
                        }
                    });
                });
            }
            compactButton(list, ui("settings.models"), () -> {
                dialog.dismiss();
                manage.run();
            });
            showSheet(dialog);
        }
    }

    android.widget.CheckBox defaultCheck(LinearLayout parent) {
        android.widget.CheckBox box = new android.widget.CheckBox(this);
        box.setText(ui("models.set_default"));
        parent.addView(box);
        return box;
    }

    private void defaultMenu(PlayerPopupMenu popup, String id, Task... tasks) {
        addModelMenuItem(popup, ui("models.set_default"), android.R.drawable.ic_menu_set_as,
                PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
            LinearLayout form = form();
            ModelPreferences prefs = work.models.defaults;
            List<android.widget.CheckBox> boxes = new ArrayList<>();
            for (Task task : tasks) {
                android.widget.CheckBox box = defaultCheck(form);
                box.setText(ui(task.label));
                box.setChecked(id.equals(prefs.get(task)));
                boxes.add(box);
            }
            showSheet(sheet(ui("models.set_default"), form).setNegativeButton(ui("common.cancel"), null)
                    .setPositiveButton(ui("common.save"), (dialog, which) -> {
                        for (int i = 0; i < tasks.length; i++) {
                            if (boxes.get(i).isChecked()) saveDefault(tasks[i], id);
                            else if (id.equals(prefs.get(tasks[i]))) saveDefault(tasks[i], ModelPreferences.AUTO);
                        }
                        renderModels();
                    }));
            return true;
        });
    }

    void saveDefault(Task task, String id) {
        boolean changed = !id.equals(work.models.defaults.get(task));
        work.models.defaults.set(task, id);
        if (changed && (task == Task.SPEECH || task == Task.CAPTIONS)) {
            session.captionBuffer.modelChanged(task);
            captionBufferIssue = null;
            captionPrebufferProgress = -1;
            captionPrebufferProgressAt = android.os.SystemClock.elapsedRealtime();
        }
    }

    List<String> enhancementKeys() {
        List<String> keys = new ArrayList<>(List.of(""));
        if (improvementModelUnavailable() == null) {
            for (ContextModelStore model : work.models.improvementModels) {
                if (model.installed()) keys.add(model.id);
            }
        }
        return keys;
    }

    String defaultLabel(String key) {
        WhisperModel detector = WhisperModel.from(key);
        if (detector != null) return detector.title;
        if (key.isEmpty()) return ui("common.auto");
        M2mModelStore translation = work.models.translationModel(key);
        if (translation != null) return translation.name;
        switch (key) {
            case ModelPreferences.GEMMA_IT:
                return work.models.gemmaIt.name;
            case ModelPreferences.LIGHT:
                return work.models.contextModel(true).name;
            case ModelPreferences.STANDARD:
                return work.models.contextModel(false).name;
            default:
                return languageName(VoskModelStore.speechLanguage(key)) + " · " + voskVariant(key);
        }
    }

    private String voskVariant(String key) {
        if (VoskModelStore.isAdded(key)) return VoskModelStore.modelName(key);
        return VoskModelStore.largeModelKeys().contains(key) ? "Large" : "Small";
    }

    private void renderModelVoiceSettings() {
        String language = modelVoiceLanguage;
        String savedVoice = AppSettings.voice(this, language);
        LinearLayout current = voiceCard(ui("settings.current_voice"), 0);
        TextView selection = processingLabel(current, languageName(language) + " · " + ui("models.checking"));
        VoicePreference[] preferences = VoicePreference.values();
        List<String> preferenceLabels = new ArrayList<>();
        for (VoicePreference preference : preferences) preferenceLabels.add(ui(preference.label));
        Spinner preferencePicker = selection(current, ui("voice.preference"), preferenceLabels,
                AppSettings.voicePreference(this).ordinal());
        boolean offline = settings.automaticCaptionBuffer;
        Runnable refreshVoice = () -> {
            CueSpeech catalog = modelVoicePreview;
            if (catalog == null || catalog.isInitializing()) return;
            VoicePreference preference = AppSettings.voicePreference(this);
            android.speech.tts.Voice voice = catalog.configuredVoice(language, savedVoice, offline);
            String voiceStatus = voice == null ? ui("settings.system_default") : getString(R.string.text_detail,
                    voice.getName(), ui(voice.isNetworkConnectionRequired() ? "voice.requires_network" : "voice.offline_label"));
            String description = getString(R.string.text_detail, languageName(language), voiceStatus);
            boolean matches = voice != null && (savedVoice.equals(voice.getName()) || preference.matches(voice));
            if (!matches && preference != VoicePreference.AUTO && catalog.supports(language)) {
                description += "\n" + ui("voice.preference_unavailable", "preference", ui(preference.label));
            }
            selection.setText(description);
        };
        LinearLayout actions = new LinearLayout(this);
        current.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        Button change = compactButton(actions, ui("settings.change_voice"), () -> {
            modelVoicePreview.stop();
            chooseVoice(language, false, false);
        });
        TextView status = new TextView(this);
        status.setTextSize(settings.textSize(14));
        Button listen = compactButton(actions, ui("settings.preview"), null);
        listen.setOnClickListener(view -> {
            CueSpeech preview = modelVoicePreview;
            status.setText("");
            status.setVisibility(View.GONE);
            if (preview.hasActiveUtterance()) preview.stop();
            else preview.preview(voiceSample(language), language, settings.dubbingVolume / 100f,
                    savedVoice, offline, null);
            updateModelVoiceButton(listen, preview);
        });
        PlayerAppearance.styleButton(listen, PlayerAppearance.ButtonRole.ACCENT, settings);
        for (Button action : new Button[]{change, listen}) {
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) action.getLayoutParams();
            params.width = 0;
            params.weight = 1;
            params.topMargin = dp(PlayerAppearance.CONTROL_GAP_DP);
        }
        current.addView(status);
        status.setVisibility(View.GONE);
        change.setEnabled(false);
        listen.setEnabled(false);

        LinearLayout data = voiceCard(ui("settings.voice_data_title"), PlayerAppearance.GROUP_GAP_DP);
        Set<String> languages = new LinkedHashSet<>();
        String source = hasVideo ? session.sourceLanguage : settings.sourceLanguage;
        String target = hasVideo && session.targetLanguage != null ? session.targetLanguage : settings.targetLanguage;
        if (source != null && !"auto".equals(source)) languages.add(Locale.forLanguageTag(source).getLanguage());
        languages.add(Locale.forLanguageTag(target).getLanguage());
        languages.add(language);
        List<TextView> dataRows = new ArrayList<>();
        for (String code : languages) {
            dataRows.add(processingLabel(data, languageName(code) + " · " + ui("models.checking")));
        }
        compactButton(data, ui("settings.voice_data"), this::openVoiceDataSettings);

        CueSpeech preview = new CueSpeech(this, message -> {
            status.setText(message);
            status.setVisibility(View.VISIBLE);
            updateModelVoiceButton(listen, modelVoicePreview);
        }, () -> updateModelVoiceButton(listen, modelVoicePreview), () -> {
            CueSpeech catalog = modelVoicePreview;
            refreshVoice.run();
            int index = 0;
            for (String code : languages) {
                dataRows.get(index++).setText(getString(R.string.text_detail, languageName(code), catalog.voiceDataStatus(code)));
            }
            change.setEnabled(true);
            listen.setEnabled(offline ? catalog.supportsOffline(language) : catalog.supports(language));
        });
        modelVoicePreview = preview;
        preferencePicker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                VoicePreference preference = preferences[position];
                if (AppSettings.voicePreference(MainActivity.this) == preference) return;
                AppSettings.saveVoicePreference(MainActivity.this, preference);
                preview.stop();
                status.setVisibility(View.GONE);
                updateModelVoiceButton(listen, preview);
                refreshVoice.run();
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        current.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(@NonNull View view) {}

            @Override public void onViewDetachedFromWindow(@NonNull View view) {
                preview.close();
                if (modelVoicePreview == preview) modelVoicePreview = null;
            }
        });
    }

    private void updateModelVoiceButton(Button button, CueSpeech preview) {
        button.setText(preview != null && preview.hasActiveUtterance() ? ui("common.stop") : ui("settings.preview"));
    }

    private LinearLayout voiceCard(String title, int topMargin) {
        LinearLayout card = column();
        PlayerAppearance.styleSurface(card, PlayerAppearance.color(this, R.attr.playerButtonSurface),
                settings.hasRaisedControls());
        int inset = dp(12);
        card.setPadding(inset, inset, inset, inset);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topMargin);
        modelForm.addView(card, params);
        TextView heading = processingLabel(card, title);
        heading.setTextSize(settings.textSize(16));
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        return card;
    }

    void openVoiceDataSettings() {
        if (modelVoicePreview != null) modelVoicePreview.stop();
        for (String action : new String[]{"com.android.settings.TTS_SETTINGS",
                android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA,
                android.provider.Settings.ACTION_SETTINGS}) {
            try {
                startActivity(new Intent(action));
                return;
            } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
                // Try the next settings entry supported by this device.
            }
        }
        storageMessage(ui("voice.install_in_device_settings"));
    }

    private void resetModelRows(String source) {
        modelForm.removeAllViews();
        if (modelTab == ModelTab.RECOGNITION) {
            modelText(ui("models.default_speech", "language", languageName(source)), false);
        } else {
            renderModelOperationStatus();
        }
    }

    private void renderModelOperationStatus() {
        ModelDownloadBackground downloads = work.models.downloads;
        String model = downloads.model();
        if (model != null && modelTab == ModelTab.forDownload(model)) {
            modelText(work.models.downloadName(model) + " · " + displayFailure(downloads.status()), false);
            if (downloads.active()) {
                LinearLayout actions = row(modelForm);
                button(actions, ui("task.details"), () -> showModelTask(model));
                if (!work.models.transferring(model)) button(actions, ui("common.cancel"), downloads::cancel);
            } else {
                compactButton(modelForm, ui("models.resume_download"), () -> downloads.enqueue(model));
            }
        }
        if (session.busy && modelTab != ModelTab.VOICE) {
            modelText(ui("models.busy"), false);
        }
    }

    private void renderRecognitionModels(OfflineModels models, String source, String defaultModel,
                                         java.util.Map<String, Long> sizes, Set<String> added) {
        Set<String> recognition = new LinkedHashSet<>();
        recognition.addAll(VoskModelStore.CATALOG_LANGUAGES);
        recognition.addAll(VoskModelStore.largeModelKeys());
        java.util.function.Predicate<String> hidden = key -> {
            OfflineModels.Operation operation = models.recognition.get(key);
            return operation != OfflineModels.Operation.DOWNLOADING
                    && operation != OfflineModels.Operation.DELETING
                    && operation != OfflineModels.Operation.DOWNLOAD_FAILED
                    && !models.voskImportErrors.containsKey(key)
                    && !models.vosk.isDownloaded(key) && !models.vosk.isBundled(key);
        };
        recognition.removeIf(hidden);
        List<String> visibleAdded = new ArrayList<>(added);
        visibleAdded.removeIf(hidden);
        renderModelOperationStatus();
        boolean recognitionAvailable = !session.busy && work.models.whisper.active() == null
                && !OfflineModels.pending(models.recognition);
        renderWhisper(recognitionAvailable && !models.downloads.active());
        modelHeader("Vosk", recognitionAvailable && !models.downloads.active(), this::showAddVoskModel);
        if (recognition.isEmpty() && visibleAdded.isEmpty()) {
            modelText(ui("models.vosk_empty"), false);
        } else if (defaultModel == null && !"auto".equals(source)) {
            modelText(ui("models.default_missing"), false);
        }
        List<String> ordered = new ArrayList<>(recognition);
        java.util.function.ToLongFunction<String> modelSize = language -> {
            Long bytes = sizes.get(language);
            return bytes == null ? -1L : bytes;
        };
        ordered.addAll(visibleAdded);
        ordered.sort(java.util.Comparator.comparingInt((String key) -> modelRank(key,
                key.equals(models.voskImportLanguage) || key.equals(models.voskDownloadLanguage)
                        || models.recognition.get(key) == OfflineModels.Operation.DOWNLOADING,
                models.vosk.isDownloaded(key) || models.vosk.isBundled(key)))
                .thenComparing(key -> languageName(VoskModelStore.speechLanguage(key)))
                .thenComparing(VoskModelStore::modelName));
        for (String language : ordered) {
            if (!language.equals(ordered.get(0))) addModelDivider();
            boolean downloaded = models.vosk.isDownloaded(language);
            OfflineModels.Operation operation = models.recognition.get(language);
            String role = VoskModelStore.modelName(language);
            boolean importing = language.equals(models.voskImportLanguage);
            if (importing || language.equals(models.voskDownloadLanguage)) {
                String importStage = models.voskImportStage;
                String status = models.recognitionCancelling() ? ui("models.cancelling")
                        : importStage != null ? ui(importStage) : ui(importing ? "models.importing" : "models.downloading");
                if (!models.recognitionCancelling() && importStage == null && models.recognitionPercent >= 0) {
                    status += " · " + models.recognitionPercent + "%";
                }
                ModelListRow row = modelRowDetails(defaultLabel(language),
                        status, language, -1, PlayerAppearance.StatusIcon.WORKING, ui("models.vosk_engine"),
                        VoskModelStore.downloadPackage(language), true);
                row.progress(importStage == null ? models.recognitionPercent : -1);
                ImageButton cancelImport = PlayerAppearance.taskCancelButton(this);
                cancelImport.setContentDescription(ui(importing ? "models.cancel_import" : "models.cancel_download",
                        "name", role));
                cancelImport.setOnClickListener(view -> models.cancelRecognitionInstall());
                cancelImport.setEnabled(!models.recognitionCancelling());
                row.addView(cancelImport, new LinearLayout.LayoutParams(dp(48), dp(48)));
                continue;
            }
            Runnable importFile = () -> {
                if (session.busy || OfflineModels.pending(models.recognition)) return;
                pendingVoskImport = language;
                pick(voskPicker, "*/*");
            };
            int rowIndex = modelForm.getChildCount();
            modelRow(language, role, downloaded, models.vosk.isBundled(language), operation,
                    models.recognitionPercent, recognitionAvailable, modelSize.applyAsLong(language),
                    models.vosk.canDownload(language) ? () -> models.downloadRecognition(language) : null,
                    () -> models.deleteRecognition(language), importFile, language);
            if ((downloaded || models.vosk.isBundled(language)) && language.equals(revealVoskModel)) {
                revealVoskModel = null;
                View row = modelForm.getChildAt(rowIndex);
                row.post(() -> row.requestRectangleOnScreen(new Rect(0, 0, row.getWidth(), row.getHeight())));
            }
        }

    }

    private void showAddVoskModel() {
        new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("models.pack_title", "name", "Vosk"))
                .setItems(new String[]{ui("models.browse_catalog"), ui("models.download_url"), ui("models.import")}, (dialog, index) -> {
                    if (index == 0) showVoskCatalog();
                    else if (index == 1) showVoskLink();
                    else {
                        pendingVoskImport = "added";
                        pick(voskPicker, "*/*");
                    }
                })
                .setNegativeButton(ui("common.cancel"), null).show();
    }

    private void showVoskCatalog() {
        Runnable parent = settingsParent;
        Runnable back = () -> showModels(ModelTab.RECOGNITION, parent);
        LinearLayout controls = form();
        LinearLayout page = settingsPage(ui("models.pack_title", "name", "Vosk"), controls, true, false);
        settingsParent = back;
        EditText search = interfaceLanguageField(controls, "models.search");
        List<String> languageCodes = new ArrayList<>(List.of(""));
        List<String> languageLabels = new ArrayList<>(List.of(ui("models.vosk_catalog_all")));
        Spinner languageFilter = selection(controls, ui("settings.language"), languageLabels, 0);
        Spinner filter = selection(controls, ui("models.vosk_catalog_filter"),
                List.of(ui("models.vosk_catalog_all"), ui("models.not_downloaded"),
                        ui("models.vosk_catalog_installed")), 0);
        android.widget.ListView results = new android.widget.ListView(this);
        page.addView(results, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView empty = new TextView(this);
        empty.setGravity(Gravity.CENTER);
        empty.setText(ui("models.vosk_catalog_loading"));
        page.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        results.setEmptyView(empty);

        List<VoskCatalog.Entry> catalog = new ArrayList<>();
        java.util.Map<VoskCatalog.Entry, String> searchIndex = new java.util.IdentityHashMap<>();
        Set<String> installed = new LinkedHashSet<>();
        ArrayAdapter<VoskCatalog.Entry> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1) {
            @Override @NonNull public View getView(int position, View recycled, @NonNull ViewGroup list) {
                LinearLayout item = recycled == null ? form() : (LinearLayout) recycled;
                item.removeAllViews();
                VoskCatalog.Entry entry = getItem(position);
                if (entry == null) return item;
                String key = entry.key;
                VoskCatalog.Entry previous = position > 0 ? getItem(position - 1) : null;
                if (previous == null || !previous.language.equals(entry.language)) {
                    TextView heading = new TextView(MainActivity.this);
                    heading.setText(languageName(entry.language));
                    heading.setTextSize(settings.textSize(16));
                    if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
                    item.addView(heading);
                }
                boolean ready = installed.contains(key);
                boolean downloadable = VoskModelStore.catalogDownloadSupported(key, entry.bytes);
                //noinspection SpellCheckingInspection
                String variant = "small".equals(entry.type) ? "Vosk Small"
                        : "big-lgraph".equals(entry.type) ? "Vosk Large (LGraph)" : "Vosk Large";
                String status = ready ? ui("models.vosk_catalog_installed")
                        : downloadable
                        ? ui("models.not_downloaded") : ui("models.vosk_catalog_unsupported");
                ModelListRow row = new ModelListRow(MainActivity.this, settings, entry.name, variant + (entry.bytes > 0 ? " · " + storageSize(entry.bytes) : "")
                        + " · " + status + (entry.obsolete ? " · " + ui("models.vosk_catalog_legacy") : ""), preferredModel(key));
                item.addView(row, new LinearLayout.LayoutParams(-1, -2));
                if (ready || downloadable) {
                    Button menu = iconButton(row, R.drawable.ic_control_more,
                            ui("models.actions", "name", entry.name), false, null);
                    menu.setOnClickListener(anchor -> {
                        PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
                        if (ready) {
                            addModelMenuItem(popup, ui("models.view_install"), android.R.drawable.ic_menu_view,
                                    PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(action -> {
                                revealVoskModel = key;
                                back.run();
                                return true;
                            });
                        } else {
                            addModelDownloadItem(popup, false, () ->
                                    confirmVoskInstall(key, null, entry.url(), entry.bytes, back));
                        }
                        popup.show();
                    });
                }
                return item;
            }
        };
        results.setAdapter(adapter);
        Runnable update = () -> {
            String query = ModelCatalogSearch.normalize(search.getText().toString().trim());
            int selected = filter.getSelectedItemPosition();
            int position = languageFilter.getSelectedItemPosition();
            String code = position > 0 && position < languageCodes.size() ? languageCodes.get(position) : "";
            adapter.setNotifyOnChange(false);
            adapter.clear();
            for (VoskCatalog.Entry entry : catalog) {
                if (!code.isEmpty() && !code.equals(entry.language)) continue;
                boolean ready = installed.contains(entry.key);
                if ((selected == 1 && ready) || (selected == 2 && !ready)) continue;
                if (query.isEmpty() || searchIndex.computeIfAbsent(entry, item ->
                        ModelCatalogSearch.normalize(languageName(item.language) + " " + item.language
                                + " " + item.name)).contains(query)) adapter.add(entry);
            }
            adapter.notifyDataSetChanged();
        };
        watchSettingsSelection(update, filter, languageFilter);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { update.run(); }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
        VoskModelStore vosk = work.models.vosk;
        java.util.function.Consumer<List<VoskCatalog.Entry>> display = entries -> {
            Set<String> ready = new LinkedHashSet<>();
            for (VoskCatalog.Entry entry : entries) {
                String key = entry.key;
                if (key != null && (vosk.isDownloaded(key) || vosk.isBundled(key))) ready.add(key);
            }
            runOnUiThread(() -> {
                if (destroyed || settingsScreen != page) return;
                installed.clear();
                installed.addAll(ready);
                searchIndex.clear();
                catalog.clear();
                catalog.addAll(entries);
                catalog.sort(java.util.Comparator.comparing((VoskCatalog.Entry item) ->
                                !item.language.equals(settings.sourceLanguage))
                        .thenComparing(item -> languageName(item.language))
                        .thenComparing(item -> item.language)
                        .thenComparing(item -> item.obsolete));
                int previous = languageFilter.getSelectedItemPosition();
                String code = previous > 0 && previous < languageCodes.size() ? languageCodes.get(previous) : "";
                languageCodes.clear();
                languageLabels.clear();
                languageCodes.add("");
                languageLabels.add(ui("models.vosk_catalog_all"));
                for (VoskCatalog.Entry entry : catalog) {
                    if (languageCodes.contains(entry.language)) continue;
                    languageCodes.add(entry.language);
                    languageLabels.add(languageName(entry.language));
                }
                ((ArrayAdapter<?>) languageFilter.getAdapter()).notifyDataSetChanged();
                languageFilter.setSelection(Math.max(0, languageCodes.indexOf(code)));
                empty.setText(ui("models.no_results"));
                update.run();
            });
        };
        android.content.Context context = getApplicationContext();
        storageIo.execute(() -> {
            try {
                display.accept(VoskCatalog.load(context));
            } catch (java.io.IOException | org.json.JSONException error) {
                runOnUiThread(() -> {
                    if (!destroyed && settingsScreen == page && catalog.isEmpty()) {
                        empty.setText(ui("models.no_results"));
                    }
                });
            }
        });
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                List<VoskCatalog.Entry> refreshed = VoskCatalog.refresh(context);
                storageIo.execute(() -> display.accept(refreshed));
            } catch (java.io.IOException | org.json.JSONException
                     | java.util.concurrent.RejectedExecutionException ignored) {
                // The packaged or last downloaded catalog remains available offline.
            }
        });
    }

    private void showModelChoices(String title, List<String> keys,
                                  java.util.function.Function<String, String> label,
                                  java.util.function.Consumer<String> select) {
        LinearLayout content = form();
        ModelChoiceDialog.show(this, settings, content, interfaceLanguageField(content, "models.search"),
                title, keys, label, select);
    }

    private void inspectAddedVoskArchive(Uri uri) {
        storageIo.execute(() -> {
            try {
                String root = VoskModelStore.archiveRoot(getContentResolver(), uri);
                long bytes = -1;
                try (android.content.res.AssetFileDescriptor file = getContentResolver().openAssetFileDescriptor(uri, "r")) {
                    if (file != null) bytes = file.getLength();
                } catch (java.io.IOException | RuntimeException ignored) {
                    // Some document providers do not report package size.
                }
                long archiveBytes = bytes;
                runOnUiThread(() -> {
                    if (destroyed || session.busy) return;
                    chooseVoskLanguage(uri, null, root, archiveBytes);
                });
            } catch (java.io.IOException | RuntimeException error) {
                runOnUiThread(() -> {
                    if (destroyed) return;
                    String reason = UiText.label("models.vosk_zip_incomplete").equals(error.getMessage())
                            ? "models.vosk_zip_invalid_root" : "models.vosk_zip_unreadable";
                    Toast.makeText(this, ui(reason), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void importVoskArchive(String key, Uri uri) {
        if (work.models.downloads.active()) return;
        work.models.importVoskModel(key, getContentResolver(), uri, failure -> {
            if (destroyed) return;
            String message = failure == null ? ui("models.vosk_import_success", "name", VoskModelStore.modelName(key))
                    : displayFailure(failure);
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
    }

    private void showVoskLink() {
        LinearLayout form = form();
        EditText url = interfaceLanguageField(form, "models.zip_url");
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        AlertDialog dialog = sheet(ui("models.download_url"), form).setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.continue"), null).create();
        showSheet(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String address = url.getText().toString().trim();
            Uri parsed = Uri.parse(address);
            String name = parsed.getLastPathSegment();
            if (!"https".equalsIgnoreCase(parsed.getScheme()) || TextUtils.isEmpty(parsed.getHost())
                    || parsed.getUserInfo() != null || name == null || !name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                url.setError(ui("models.zip_url"));
                return;
            }
            if (VoskModelStore.keyForPackage("und", name) == null) {
                url.setError(ui("models.vosk_invalid_name"));
                return;
            }
            dialog.dismiss();
            chooseVoskLanguage(null, address, name, -1);
        });
    }

    private void chooseVoskLanguage(Uri archive, String address, String name, long bytes) {
        String key = VoskModelStore.keyForPackage("und", name);
        if (key == null) {
            Toast.makeText(this, ui("models.vosk_invalid_name"), Toast.LENGTH_LONG).show();
        } else if (!VoskModelStore.isAdded(key)) {
            confirmVoskInstall(key, archive, address, bytes);
        } else {
            Set<String> codes = new LinkedHashSet<>(java.util.Arrays.asList(Locale.getISOLanguages()));
            for (Locale locale : Locale.getAvailableLocales()) {
                codes.add(locale.getLanguage());
            }
            codes.removeIf(code -> !code.equals(LanguageUtils.recognitionLanguage(code, null)));
            List<String> languages = new ArrayList<>(codes);
            languages.sort(java.util.Comparator.comparing(this::languageName,
                    java.text.Collator.getInstance(Locale.forLanguageTag(interfaceLanguages.selected().id))));
            showModelChoices(ui("models.choose_speech_language"), languages,
                    code -> languageName(code) + " · " + code,
                    code -> confirmVoskInstall(VoskModelStore.keyForPackage(code, name), archive, address, bytes));
        }
    }

    private String voskInstallStatus(String key) {
        VoskModelStore vosk = work.models.vosk;
        return ui(vosk.isDownloaded(key) ? "models.downloaded"
                : vosk.isBundled(key) ? "models.bundled" : "models.not_downloaded");
    }

    private String revealVoskModel;

    private void confirmVoskInstall(String key, Uri archive, String address, long bytes) {
        confirmVoskInstall(key, archive, address, bytes, null);
    }

    private void confirmVoskInstall(String key, Uri archive, String address, long bytes, Runnable beforeInstall) {
        VoskModelStore vosk = work.models.vosk;
        boolean installed = vosk.isDownloaded(key) || vosk.isBundled(key);
        LinearLayout details = form();
        addLabel(details, VoskModelStore.downloadPackage(key));
        addLabel(details, languageName(VoskModelStore.speechLanguage(key)));
        if (bytes > 0) addLabel(details, storageSize(bytes));
        addLabel(details, voskInstallStatus(key));
        AlertDialog dialog = sheet(ui("models.add_recognition"), details)
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui(installed ? "models.view_install"
                        : archive == null ? "models.download" : "models.import"), null).create();
        showSheet(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!installed && (session.busy || OfflineModels.pending(work.models.recognition)
                    || work.models.downloads.active())) {
                Toast.makeText(this, ui("models.busy"), Toast.LENGTH_LONG).show();
                return;
            }
            if (!installed && address != null && !vosk.rememberDownload(key, address)) {
                Toast.makeText(this, ui("models.download_error"), Toast.LENGTH_LONG).show();
                return;
            }
            revealVoskModel = key;
            dialog.dismiss();
            if (beforeInstall != null) beforeInstall.run();
            if (installed) renderModels();
            else if (archive == null) work.models.downloadRecognition(key);
            else importVoskArchive(key, archive);
        });
    }

    private void renderM2mModel(OfflineModels models, M2mModelStore model) {
        OfflineModels.M2mInstall install = models.m2mInstall(model);
        boolean supported = ContextModelStore.supported();
        boolean installed = model.installed();
        long partialBytes = install.active ? 0 : model.partialBytes();
        long bytes = installed ? model.installedBytes() : -1;
        String status = installed ? ui(model.runtime.state().label) : ui("models.not_downloaded_size", "size", model.downloadSize);
        PlayerAppearance.StatusIcon icon = installed && model.runtime.state() == TelegramModelState.LOADING
                ? PlayerAppearance.StatusIcon.WORKING : installed ? PlayerAppearance.StatusIcon.SUCCESS
                : PlayerAppearance.StatusIcon.WARNING;
        if (!supported) {
            status = ui("models.requires_arm64");
            icon = PlayerAppearance.StatusIcon.WARNING;
        } else if (install.active) {
            status = m2mStatus(models, model);
            icon = PlayerAppearance.StatusIcon.WORKING;
        } else if (install.error != null) {
            String failure = displayFailure(install.error);
            status = installed ? ui("models.downloaded") + " · " + failure : status + "\n" + failure;
            icon = PlayerAppearance.StatusIcon.ERROR;
        }
        String repairError = installed && supported && !install.active ? model.repairError() : null;
        if (repairError != null) {
            status = ui("models.repair_needed") + "\n" + displayFailure(repairError);
            if (install.error != null) status += "\n" + displayFailure(install.error);
            icon = PlayerAppearance.StatusIcon.ERROR;
        }
        if (partialBytes > 0) status += "\n" + ui("models.partial_size", "size", storageSize(partialBytes));
        ModelListRow row = modelRowDetails(model.name, status, model.id, bytes, icon, model.family(), null, false);
        if (install.active) row.progress(models.downloadPercent(model.id));
        if (!supported && partialBytes == 0) return;
        addModelStorageShortcut(install.error);
        if (install.active) {
            ImageButton cancelInstall = PlayerAppearance.taskCancelButton(this);
            cancelInstall.setOnClickListener(view -> {
                if (install.active) models.toggleM2mDownload(model);
            });
            cancelInstall.setEnabled(!install.cancelled);
            row.addView(cancelInstall, new LinearLayout.LayoutParams(dp(48), dp(48)));
            return;
        }
        Button menu = iconButton(row, R.drawable.ic_control_more, ui("models.actions", "name", model.name),
                false, null);
        menu.setEnabled(!session.busy);
        menu.setOnClickListener(anchor -> {
            PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
            if (session.busy || install.active) return;
            modelInfo(popup, row);
            if (installed && supported && repairError == null)
                defaultMenu(popup, model.id, Task.SENTENCE, Task.CAPTIONS, Task.TELEGRAM);
            if (!supported) {
                addPartialModelDelete(popup, partialBytes, () -> models.deleteM2mModel(model, true));
                popup.show();
                return;
            }
            if (!model.installed()) {
                addModelDownloadItem(popup, install.error != null, partialBytes > 0, () -> {
                    if (!session.busy && !install.active && !model.installed()) models.toggleM2mDownload(model);
                });
                addModelMenuItem(popup, ui("models.import"), R.drawable.ic_control_download,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    pickM2mFiles(models, model);
                    return true;
                });
            } else {
                addModelMenuItem(popup, ui("models.export"), android.R.drawable.ic_menu_save,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    pickModelExport(model.id);
                    return true;
                });
                addModelMenuItem(popup, ui("models.reinstall"), R.drawable.ic_control_download,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    confirmM2mReinstall(models, model);
                    return true;
                });
                addModelMenuItem(popup, PlayerAppearance.dangerLabel(this, ui("models.delete")),
                    R.drawable.ic_control_delete, PlayerAppearance.IconRole.DELETE).setOnMenuItemClickListener(item -> {
                    if (session.busy) return true;
                    new PlayerAppearance.DialogBuilder(this, settings)
                            .positiveRole(PlayerAppearance.ButtonRole.CONFIRM_DELETE)
                            .setTitle(ui("models.delete_dialog", "name", model.name))
                            .setMessage(ui("models.reclaim_size", "size", storageSize(model.installedBytes())))
                            .setNegativeButton(ui("common.cancel"), null)
                            .setPositiveButton(ui("common.delete"), (dialog, which) -> {
                                if (!session.busy) models.deleteM2mModel(model, false);
                            }).show();
                    return true;
                });
            }
            addPartialModelDelete(popup, partialBytes, () -> models.deleteM2mModel(model, true));
            popup.show();
        });
    }

    String m2mStatus(OfflineModels models, M2mModelStore model) {
        OfflineModels.M2mInstall install = models.m2mInstall(model);
        if (install.active) {
            if (install.cancelled) return ui("models.cancelling");
            return ui(install.importing ? "models.import_progress" : "models.download_progress",
                    "progress", storageSize(install.bytes) + (install.total > 0 ? " / " + storageSize(install.total) : ""));
        }
        if (install.error != null) return displayFailure(install.error);
        return model.installed() ? ui("models.installed")
                : ui("models.not_downloaded_size", "size", model.downloadSize);
    }

    private void pickM2mFiles(OfflineModels models, M2mModelStore model) {
        OfflineModels.M2mInstall install = models.m2mInstall(model);
        if (session.busy || install.active) return;
        (model == models.gemma ? gemmaPicker : model == models.hy ? hyPicker
                : model.large ? m2mLargePicker : m2mPicker).launch(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, model.catalog == null));
    }

    private void renderTranslationModels(OfflineModels models, String source) {
        String target = LanguageUtils.normalizeLanguage(settings.targetLanguage, AppSettings.DEFAULT_TARGET_LANGUAGE);
        String pair = ("auto".equals(source) ? ui("common.auto") : languageName(source)) + " → " + languageName(target);
        String status = source.equals(target) ? ui("models.same_language")
                : !ContextModelStore.supported() ? ui("models.requires_arm64")
                : !M2mModelStore.supportsPair(source, target) ? ui("models.m2m_pair_unsupported")
                : ui("models.direct");
        modelText(pair + " · " + status, false);
        renderTranslationPack(models, models.gemma);
        renderTranslationPack(models, models.hy);
        List<M2mModelStore> entries = new ArrayList<>(List.of(models.m2m, models.m2mLarge));
        modelHeader("M2M100", !session.busy, () -> {
            LinearLayout list = form();
            AlertDialog dialog = sheet(ui("models.pack_title", "name", "M2M100"), list)
                    .setNegativeButton(ui("common.close"), null).create();
            for (M2mModelStore model : entries) {
                catalogRow(list, dialog, model.name, model.installed() ? storageSize(model.installedBytes())
                        : model.downloadSize, model == models.m2m, model.installed(),
                        () -> showAddM2mModel(models, model));
            }
            showSheet(dialog);
        });
        entries.sort(java.util.Comparator.comparingInt(model ->
                modelRank(model.id, models.m2mInstall(model).active, model.installed())));
        boolean hasRow = false;
        for (M2mModelStore model : entries) {
            OfflineModels.M2mInstall install = models.m2mInstall(model);
            if (!install.active && !model.installed() && install.error == null && model.partialBytes() == 0) continue;
            if (hasRow) addModelDivider();
            renderM2mModel(models, model);
            hasRow = true;
        }
        if (!hasRow) modelText(ui("models.empty_hint"), false);
        modelHeader("ML Kit", !session.busy, this::showMlPacks);
        modelText(ui("ml.manage"), false);
        LinearLayout mlRow = new LinearLayout(this);
        modelForm.addView(mlRow);
        Button mlMenu = iconButton(mlRow, R.drawable.ic_control_more, ui("models.actions", "name", "ML Kit"), false, null);
        mlMenu.setOnClickListener(anchor -> {
            PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
            defaultMenu(popup, ModelPreferences.ML, Task.SENTENCE, Task.CAPTIONS, Task.TELEGRAM);
            popup.show();
        });
    }

    private void renderTranslationPack(OfflineModels models, M2mModelStore model) {
        modelHeader(model.family(), !session.busy, () -> {
            LinearLayout list = form();
            AlertDialog dialog = sheet(ui("models.pack_title", "name", model.family()), list)
                    .setNegativeButton(ui("common.close"), null).create();
            catalogRow(list, dialog, model.name, model.downloadSize, false, model.installed(),
                    () -> showAddM2mModel(models, model));
            showSheet(dialog);
        });
        OfflineModels.M2mInstall install = models.m2mInstall(model);
        if (model.installed() || install.active || install.error != null || model.partialBytes() > 0)
            renderM2mModel(models, model);
        else modelText(ui("models.empty_hint"), false);
    }

    void showMlPacks() {
        com.google.mlkit.common.model.RemoteModelManager manager =
                com.google.mlkit.common.model.RemoteModelManager.getInstance();
        manager.getDownloadedModels(com.google.mlkit.nl.translate.TranslateRemoteModel.class)
                .addOnCompleteListener(this, task -> {
                    if (destroyed) return;
                    if (!task.isSuccessful()) {
                        Toast.makeText(this, ui("ml.error"), Toast.LENGTH_LONG).show();
                        return;
                    }
                    java.util.Set<String> installed = new java.util.HashSet<>();
                    for (com.google.mlkit.nl.translate.TranslateRemoteModel model : task.getResult())
                        installed.add(model.getLanguage());
                    List<String> codes = new ArrayList<>(com.google.mlkit.nl.translate.TranslateLanguage.getAllLanguages());
                    codes.remove("en");
                    codes.sort(java.util.Comparator.comparing((String code) -> !installed.contains(code))
                            .thenComparing(this::languageName));
                    String[] labels = codes.stream().map(code -> languageName(code) + " (" + code + ")"
                            + (installed.contains(code) ? " · " + ui("models.installed") : "")).toArray(String[]::new);
                    showSheet(new PlayerAppearance.DialogBuilder(this, settings).setTitle("ML Kit")
                            .setItems(labels, (dialog, index) -> {
                                String code = codes.get(index);
                                boolean remove = installed.contains(code);
                                String action = ui(remove ? "models.delete" : "models.download");
                                showSheet(new PlayerAppearance.DialogBuilder(this, settings)
                                        .setTitle(action + " · ML Kit").setMessage(languageName(code))
                                        .setNegativeButton(ui("common.cancel"), null)
                                        .setPositiveButton(action, (window, which) -> {
                                            com.google.mlkit.nl.translate.TranslateRemoteModel pack =
                                                    new com.google.mlkit.nl.translate.TranslateRemoteModel.Builder(code).build();
                                            Toast.makeText(this, action + " · " + code, Toast.LENGTH_SHORT).show();
                                            (remove ? manager.deleteDownloadedModel(pack) : manager.download(pack,
                                                    new com.google.mlkit.common.model.DownloadConditions.Builder().build()))
                                                    .addOnCompleteListener(this, done -> Toast.makeText(this,
                                                            done.isSuccessful() ? "ML Kit · " + code + " ✓" : ui("ml.error"),
                                                            Toast.LENGTH_LONG).show());
                                        }));
                            }).setNegativeButton(ui("common.close"), null));
                });
    }

    private boolean isM2mInstallBlocked(OfflineModels models, M2mModelStore model) {
        if (!ContextModelStore.supported()) {
            Toast.makeText(this, ui("models.requires_arm64"), Toast.LENGTH_LONG).show();
        } else if (session.busy) {
            Toast.makeText(this, ui("models.busy"), Toast.LENGTH_LONG).show();
        } else if (models.m2mInstall(model).active) {
            Toast.makeText(this, m2mStatus(models, model), Toast.LENGTH_LONG).show();
        } else {
            return false;
        }
        return true;
    }

    private void confirmM2mReinstall(OfflineModels models, M2mModelStore model) {
        if (isM2mInstallBlocked(models, model)) return;
        new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui("models.reinstall_dialog", "name", model.name))
                .setMessage(ui("models.reinstall_m2m_help"))
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.select_file"), (dialog, which) -> pickM2mFiles(models, model))
                .show();
    }

    void showTranslationModelSetup(M2mModelStore model) {
        if (model.ml) showMlPacks();
        else showAddM2mModel(work.models, model);
    }

    void showAddM2mModel(OfflineModels models, M2mModelStore model) {
        showAddM2mModel(models, model, () -> {});
    }

    void showAddM2mModel(OfflineModels models, M2mModelStore model, Runnable onInstall) {
        if (model.ml) { showMlPacks(); return; }
        if (model.installed()) {
            confirmM2mReinstall(models, model);
            return;
        }
        if (isM2mInstallBlocked(models, model)) return;
        long partialBytes = model.partialBytes();
        String[] actions = partialBytes > 0
                ? new String[]{ui("models.resume_download"), ui("models.import"), ui("models.delete_partial")}
                : new String[]{ui("models.download"), ui("models.import")};
        new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(model.name)
                .setItems(actions, (dialog, index) -> {
                    if (isM2mInstallBlocked(models, model)) return;
                    if (model.installed()) {
                        Toast.makeText(this, ui("models.installed"), Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (index == 0) {
                        models.toggleM2mDownload(model);
                        if (model.id.equals(models.downloads.model()) && models.downloads.active()) onInstall.run();
                        else Toast.makeText(this, ui("models.named_download_failed", "name", model.name),
                                Toast.LENGTH_LONG).show();
                    } else if (index == 1) {
                        onInstall.run();
                        pickM2mFiles(models, model);
                    } else confirmPartialModelDelete(partialBytes, () -> models.deleteM2mModel(model, true));
                })
                .setNegativeButton(ui("common.cancel"), null).show();
    }

    private ContextModelStore revealImprovementModel;

    private void showImprovementCatalog(OfflineModels models) {
        LinearLayout list = form();
        AlertDialog dialog = sheet(ui("models.pack_title", "name", ui("models.improvement")), list)
                .setNegativeButton(ui("common.close"), null).create();
        for (ContextModelStore model : models.improvementModels) {
            boolean installed = model.installed();
            String size = installed ? storageSize(model.file.length()) : model.sizeLabel;
            ModelListRow row = new ModelListRow(this, settings, model.name,
                    packageSummary(size, model == models.contextModel(true), installed), false);
            list.addView(row);
            Button menu = iconButton(row, R.drawable.ic_control_more,
                    ui("models.actions", "name", model.name), false, null);
            menu.setEnabled(installed || (!session.busy && !models.contextPending()
                    && improvementModelUnavailable() == null));
            menu.setOnClickListener(anchor -> {
                PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
                if (model.installed()) {
                    addModelMenuItem(popup, ui("models.view_install"), android.R.drawable.ic_menu_view,
                            PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                        dialog.dismiss();
                        revealImprovementModel = model;
                        renderModels();
                        return true;
                    });
                } else {
                    addImprovementInstallItems(popup, models, model, false, dialog::dismiss);
                }
                popup.show();
            });
            row.details.setOnClickListener(view -> { if (menu.isEnabled()) menu.performClick(); });
        }
        showSheet(dialog);
    }

    private void addImprovementInstallItems(PlayerPopupMenu popup, OfflineModels models, ContextModelStore model,
                                     boolean retry, Runnable beforeInstall) {
        if (!model.installed()) addModelDownloadItem(popup, retry, model.partialBytes() > 0, () -> {
            if (!models.contextPending() && !model.installed()) {
                beforeInstall.run();
                models.downloadContextModel(model);
            }
        });
        addModelMenuItem(popup, ui(model.installed() ? "models.reinstall" : "models.import"),
                R.drawable.ic_control_download, PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
            if (!session.busy && !models.contextPending()) {
                beforeInstall.run();
                pick(model == models.gemmaIt ? gemmaItPicker : model == models.contextModel(true) ? qwenLightPicker : qwenPicker, "*/*");
            }
            return true;
        });
    }

    private void renderImprovementModels(OfflineModels models) {
        modelHeader(ui("models.improvement"), !session.busy, () -> showImprovementCatalog(models));
        String unavailable = improvementModelUnavailable();
        if (unavailable != null) modelText(unavailable, false);
        boolean first = true;
        List<ContextModelStore> entries = new ArrayList<>(models.improvementModels);
        entries.sort(java.util.Comparator.comparingInt(model -> modelRank(
                model.id,
                models.contextOperationModel == model && models.contextPending(), model.installed())));
        for (ContextModelStore model : entries) {
            boolean operation = models.contextOperationModel == model
                    && (models.contextPending() || models.contextError != null);
            if (!model.installed() && !operation && model.partialBytes() == 0) continue;
            if (!first) addModelDivider();
            first = false;
            renderImprovementModel(models, model, unavailable == null);
        }
        if (first) modelText(ui("models.empty_hint"), false);
    }

    private void renderImprovementModel(OfflineModels models, ContextModelStore model, boolean backendAvailable) {
        boolean installed = model.installed();
        boolean active = models.contextPending() && models.contextOperationModel == model;
        long partialBytes = active ? 0 : model.partialBytes();
        String error = models.contextOperationModel == model ? models.contextError : null;
        String status = installed ? ui(model.runtime.state().label) : ui("models.not_downloaded_size", "size", model.sizeLabel);
        PlayerAppearance.StatusIcon icon = installed && model.runtime.state() == TelegramModelState.LOADING
                ? PlayerAppearance.StatusIcon.WORKING : installed ? PlayerAppearance.StatusIcon.SUCCESS
                : PlayerAppearance.StatusIcon.WARNING;
        if (active) {
            String progress = storageSize(models.contextBytes);
            if (models.contextTotal > 0) progress += " / " + storageSize(models.contextTotal);
            status = models.contextCancelling() ? ui("models.cancelling")
                    : ui(models.contextImporting ? "models.import_progress" : "models.download_progress", "progress", progress);
            icon = PlayerAppearance.StatusIcon.WORKING;
        } else if (error != null) {
            status += "\n" + displayFailure(error);
            icon = PlayerAppearance.StatusIcon.ERROR;
        }
        if (partialBytes > 0) status += "\n" + ui("models.partial_size", "size", storageSize(partialBytes));
        ModelListRow row = modelRowDetails(model.name, status, model.id,
                installed && !active ? model.file.length() : -1, icon, ui("models.improvement"), null, false);
        if (active) row.progress(models.downloadPercent(model.downloadKey));
        if (revealImprovementModel == model) {
            revealImprovementModel = null;
            row.post(() -> row.requestRectangleOnScreen(new Rect(0, 0, row.getWidth(), row.getHeight())));
        }
        addModelStorageShortcut(error);
        if (active) {
            ImageButton cancel = PlayerAppearance.taskCancelButton(this);
            cancel.setContentDescription(ui(models.contextImporting ? "models.cancel_import" : "models.cancel_download",
                    "name", model.name));
            cancel.setEnabled(!models.contextCancelling());
            cancel.setOnClickListener(view -> {
                if (models.contextOperationModel == model) models.cancelContextDownload();
            });
            row.addView(cancel, new LinearLayout.LayoutParams(dp(48), dp(48)));
            return;
        }
        Button menu = iconButton(row, R.drawable.ic_control_more, ui("models.actions", "name", model.name), false, null);
        menu.setEnabled(!session.busy && !models.contextPending());
        menu.setOnClickListener(anchor -> {
            if (session.busy || models.contextPending()) return;
            PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
            modelInfo(popup, row);
            if (installed && backendAvailable) defaultMenu(popup, model.id,
                    Task.ORIGINAL, Task.TRANSLATED);
            if (backendAvailable) addImprovementInstallItems(popup, models, model, error != null, () -> {});
            if (installed) {
                addModelMenuItem(popup, ui("models.export"), android.R.drawable.ic_menu_save,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    pickModelExport(model.id);
                    return true;
                });
                addModelMenuItem(popup, PlayerAppearance.dangerLabel(this, ui("models.delete")),
                        R.drawable.ic_control_delete, PlayerAppearance.IconRole.DELETE).setOnMenuItemClickListener(item -> {
                    if (session.busy || models.contextPending() || !model.installed()) return true;
                    showSheet(new PlayerAppearance.DialogBuilder(this, settings)
                            .positiveRole(PlayerAppearance.ButtonRole.CONFIRM_DELETE)
                            .setTitle(ui("models.delete_dialog", "name", model.name))
                            .setMessage(ui("models.reclaim_size", "size", storageSize(model.file.length())))
                            .setNegativeButton(ui("common.cancel"), null)
                            .setPositiveButton(ui("common.delete"), (dialog, which) -> {
                                if (!session.busy) models.deleteContextModel(model, false);
                            }));
                    return true;
                });
            }
            addPartialModelDelete(popup, partialBytes, () -> models.deleteContextModel(model, true));
            popup.show();
        });
    }

    private void addPartialModelDelete(PlayerPopupMenu popup, long bytes, Runnable delete) {
        if (bytes <= 0) return;
        String title = ui("models.delete_partial");
        addModelMenuItem(popup, PlayerAppearance.dangerLabel(this, title),
                R.drawable.ic_control_delete, PlayerAppearance.IconRole.DELETE).setOnMenuItemClickListener(item -> {
            if (!session.busy) confirmPartialModelDelete(bytes, delete);
            return true;
        });
    }

    private void confirmPartialModelDelete(long bytes, Runnable delete) {
        showSheet(new PlayerAppearance.DialogBuilder(this, settings)
                .positiveRole(PlayerAppearance.ButtonRole.CONFIRM_DELETE)
                .setTitle(ui("models.delete_partial"))
                .setMessage(ui("models.reclaim_size", "size", storageSize(bytes)))
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.delete"), (dialog, which) -> {
                    if (!session.busy) delete.run();
                }));
    }

    private void addModelDivider() {
        View divider = new View(this);
        divider.setBackgroundColor(PlayerAppearance.color(this, android.R.attr.textColorSecondary));
        divider.setAlpha(0.2f);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, dp(1));
        layout.setMargins(dp(8), 0, dp(8), 0);
        modelForm.addView(divider, layout);
    }

    private android.view.MenuItem addModelMenuItem(PlayerPopupMenu popup, CharSequence label, int icon,
                                                   PlayerAppearance.IconRole role) {
        android.view.MenuItem item = popup.add(label);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            item.setIcon(icon).setIconTintList(role.tint(this));
        }
        return item;
    }

    private void addModelDownloadItem(PlayerPopupMenu popup, boolean retry, Runnable download) {
        addModelDownloadItem(popup, retry, false, download);
    }

    private void addModelDownloadItem(PlayerPopupMenu popup, boolean retry, boolean resume, Runnable download) {
        addModelMenuItem(popup, ui(resume ? "models.resume_download" : retry ? "models.retry" : "models.download"),
                R.drawable.ic_control_download,
                PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
            if (!session.busy) download.run();
            return true;
        });
    }

    private void modelRow(String language, String role, boolean downloaded, boolean bundled, OfflineModels.Operation operation,
                          int percent, boolean enabled, long bytes, Runnable download, Runnable delete, Runnable importFile,
                          String exportModel) {
        String name = languageName(language);
        boolean recognition = modelTab == ModelTab.RECOGNITION;
        boolean added = recognition && VoskModelStore.isAdded(language);
        String downloadError = recognition ? work.models.recognitionErrors.get(language) : null;
        String loadError = recognition && downloaded ? work.models.vosk.loadError(language) : null;
        String status = downloaded ? ui(recognition
                ? work.models.recognitionRuntime(work.models.vosk.modelKey(language)).state().label : "models.downloaded")
                : bundled ? ui("models.bundled") : ui("models.not_downloaded");
        PlayerAppearance.StatusIcon icon = downloaded || bundled ? PlayerAppearance.StatusIcon.SUCCESS
                : role.isEmpty() ? PlayerAppearance.StatusIcon.NEUTRAL : PlayerAppearance.StatusIcon.WARNING;
        if (operation != null) {
            switch (operation) {
                case DOWNLOADING:
                    status = percent < 0 ? ui("models.downloading")
                            : ui("models.install_progress", "percent", Integer.toString(percent));
                    icon = PlayerAppearance.StatusIcon.WORKING;
                    break;
                case DELETING:
                    status = ui("models.deleting");
                    icon = PlayerAppearance.StatusIcon.WORKING;
                    break;
                case DOWNLOAD_FAILED:
                    status = downloadError == null
                            ? ui("models.download_error") : displayFailure(downloadError);
                    icon = PlayerAppearance.StatusIcon.ERROR;
                    break;
                case DELETE_FAILED:
                    status = ui("models.delete_failed");
                    icon = PlayerAppearance.StatusIcon.ERROR;
                    break;
            }
        }
        if (operation == null && loadError != null) {
            status = displayFailure(loadError);
            icon = PlayerAppearance.StatusIcon.ERROR;
        }
        String importError = recognition ? work.models.voskImportErrors.get(language) : null;
        if (importError != null && operation == null) {
            status += "\n" + displayFailure(importError);
            icon = PlayerAppearance.StatusIcon.ERROR;
        }
        if (added && operation == null && !downloaded && ("vosk:" + language).equals(work.models.downloads.model())) {
            status = displayFailure(work.models.downloads.status());
            icon = PlayerAppearance.StatusIcon.WORKING;
        }
        ModelListRow row = modelRowDetails(defaultLabel(language),
                status, language, downloaded ? bytes : -1, icon, ui("models.vosk_engine"),
                VoskModelStore.downloadPackage(language), true);
        if (operation == OfflineModels.Operation.DOWNLOADING) row.progress(percent);
        if ((bundled && !downloaded && importFile == null) || operation == OfflineModels.Operation.DOWNLOADING
                || operation == OfflineModels.Operation.DELETING) return;
        boolean retry = operation == OfflineModels.Operation.DOWNLOAD_FAILED;
        Button menu = iconButton(row, R.drawable.ic_control_more, ui("models.actions", "name", name), false, null);
        menu.setEnabled(enabled);
        addModelStorageShortcut(downloadError);
        menu.setOnClickListener(anchor -> {
            PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
            if (recognition && (downloaded || bundled) && loadError == null)
                defaultMenu(popup, language, Task.TRANSCRIPT, Task.SPEECH, Task.TELEGRAM_ASR);
            if (recognition) {
                addModelMenuItem(popup, ui("models.browse_catalog"), android.R.drawable.ic_menu_search,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    showVoskCatalog();
                    return true;
                });
                addModelMenuItem(popup, ui("models.download_url"), R.drawable.ic_control_download,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    showVoskLink();
                    return true;
                });
            }
            modelInfo(popup, row);
            if (loadError != null && download != null) {
                addModelMenuItem(popup, ui("models.redownload"), R.drawable.ic_control_download,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    if (!session.busy) download.run();
                    return true;
                });
            } else if (!downloaded && !bundled && download != null) {
                addModelDownloadItem(popup, retry, download);
            }
            if (importFile != null) {
                addModelMenuItem(popup, downloaded ? ui("models.reinstall") : ui("models.import"), R.drawable.ic_control_download,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    if (!session.busy) importFile.run();
                    return true;
                });
            }
            if (!downloaded) {
                popup.show();
                return;
            }
            if (recognition && loadError == null) {
                addModelMenuItem(popup, ui("models.use_next"), android.R.drawable.ic_menu_set_as,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    if (session.busy || !work.models.vosk.isDownloaded(language)) return true;
                    work.models.vosk.preferModel(language);
                    settings.sourceLanguage = VoskModelStore.speechLanguage(language);
                    settings.save(this);
                    renderModels();
                    return true;
                });
            }
            if (exportModel != null) {
                addModelMenuItem(popup, ui("models.export"), android.R.drawable.ic_menu_save,
                        PlayerAppearance.IconRole.MODEL).setOnMenuItemClickListener(item -> {
                    pickModelExport(exportModel);
                    return true;
                });
            }
            addModelMenuItem(popup, PlayerAppearance.dangerLabel(this, ui("models.delete")),
                    R.drawable.ic_control_delete, PlayerAppearance.IconRole.DELETE).setOnMenuItemClickListener(item -> {
                if (session.busy) return true;
                new PlayerAppearance.DialogBuilder(this, settings)
                        .positiveRole(PlayerAppearance.ButtonRole.CONFIRM_DELETE)
                        .setTitle(ui("models.delete_dialog", "name", name))
                        .setMessage((bytes >= 0
                                ? ui("models.reclaim_size", "size", storageSize(bytes))
                                : ui("models.unmeasured"))
                                + "\n" + ui(bundled ? "models.bundled_fallback" : "models.redownload_required"))
                        .setNegativeButton(ui("common.cancel"), null)
                        .setPositiveButton(ui("common.delete"), (dialog, which) -> {
                            if (!session.busy) delete.run();
                        }).show();
                return true;
            });
            popup.show();
        });
    }

    private ModelListRow modelRowDetails(String name, String status, String id, long installedBytes,
                                         PlayerAppearance.StatusIcon icon, String engine,
                                         String downloadPackage, boolean showUnknownSize) {
        String summary = installedBytes < 0 ? status : storageSize(installedBytes) + " · " + status;
        ModelListRow row = new ModelListRow(this, settings, name, summary, preferredModel(id));
        if (icon != PlayerAppearance.StatusIcon.SUCCESS) icon.apply(row.description);
        LinearLayout details = row.details;
        details.setFocusable(true);
        details.setOnClickListener(view -> {
            String message = engine + "\n" + status;
                if (downloadPackage != null) message += "\n" + ui("models.package_name", "name", downloadPackage);
            if (installedBytes >= 0) {
                message += "\n" + ui("models.installed_size", "size", storageSize(installedBytes));
            } else if (showUnknownSize) {
                message += "\n" + ui("storage.unknown_size");
            }
            new PlayerAppearance.DialogBuilder(this, settings)
                    .setTitle(ui("models.info", "name", name))
                    .setMessage(message)
                    .setNegativeButton(ui("common.close"), null).show();
        });
        modelForm.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private void addModelStorageShortcut(String error) {
        if (StorageSpace.isLowSpace(error)) {
            compactButton(modelForm, ui("settings.storage"), this::openStorageFromDownload);
        }
    }

    void modelText(String label, boolean heading) {
        modelForm.addView(createModelText(label, heading));
    }

    private TextView createModelText(String label, boolean heading) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(settings.textSize(heading ? 18 : 14));
        text.setPadding(dp(8), dp(heading ? 14 : 6), dp(8), dp(4));
        if (heading) {
            text.setTypeface(null, Typeface.BOLD);
            if (android.os.Build.VERSION.SDK_INT >= 28) text.setAccessibilityHeading(true);
        }
        return text;
    }

    private void showTelegramSettings() {
        LinearLayout form = form();
        settingsPage(ui("settings.telegram"), form, true);
        form.setPadding(dp(20), dp(12), dp(20), dp(20));
        LinearLayout card = column();
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        PlayerAppearance.styleSurface(card,
                PlayerAppearance.color(this, android.R.attr.colorBackgroundFloating), false);
        form.addView(card, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout identity = row(card);
        identity.setGravity(Gravity.CENTER_VERTICAL);
        telegramSettingsAvatar = new TextView(this);
        telegramSettingsAvatar.setTextSize(settings.textSize(20));
        telegramSettingsAvatar.setTypeface(null, Typeface.BOLD);
        telegramSettingsAvatar.setGravity(Gravity.CENTER);
        telegramSettingsAvatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.graphics.drawable.GradientDrawable avatarBackground = new android.graphics.drawable.GradientDrawable();
        avatarBackground.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        avatarBackground.setColor(PlayerAppearance.color(this, android.R.attr.colorBackground));
        telegramSettingsAvatar.setBackground(avatarBackground);
        telegramSettingsAvatar.setVisibility(View.GONE);
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        avatarParams.setMarginEnd(dp(12));
        identity.addView(telegramSettingsAvatar, avatarParams);
        LinearLayout profileText = column();
        identity.addView(profileText, new LinearLayout.LayoutParams(0, -2, 1));
        telegramSettingsProfile = column();
        telegramProfileClient = null;
        profileText.addView(telegramSettingsProfile, new LinearLayout.LayoutParams(-1, -2));
        telegramSettingsStatus = new TextView(this);
        telegramSettingsStatus.setTextSize(settings.textSize(14));
        telegramSettingsStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        profileText.addView(telegramSettingsStatus);
        telegramSettingsDescription = new TextView(this);
        telegramSettingsDescription.setTextSize(settings.textSize(14));
        telegramSettingsDescription.setPadding(0, dp(8), 0, 0);
        card.addView(telegramSettingsDescription);
        telegramSettingsProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        card.addView(telegramSettingsProgress, new LinearLayout.LayoutParams(dp(24), dp(24)));
        telegramSettingsAction = compactButton(card, "", this::handleTelegramSettingsAction);
        telegramSettingsAction.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));

        LinearLayout shortcuts = column();
        PlayerAppearance.styleSurface(shortcuts,
                PlayerAppearance.color(this, android.R.attr.colorBackgroundFloating), false);
        shortcuts.setClipToOutline(true);
        LinearLayout.LayoutParams shortcutParams = new LinearLayout.LayoutParams(-1, -2);
        shortcutParams.topMargin = dp(PlayerAppearance.CONTROL_GAP_DP);
        form.addView(shortcuts, shortcutParams);
        addTelegramSettingsRow(shortcuts, "telegram.account_open_link", R.drawable.ic_control_telegram,
                true, () -> telegramContent().input());
        View divider = new View(this);
        divider.setBackgroundColor(PlayerAppearance.color(this, android.R.attr.textColorSecondary));
        divider.setAlpha(0.24f);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, dp(1));
        dividerParams.setMarginStart(dp(16));
        dividerParams.setMarginEnd(dp(16));
        shortcuts.addView(divider, dividerParams);
        addTelegramSettingsRow(shortcuts, "telegram.history", R.drawable.ic_telegram_history_bookmark,
                true, () -> telegramContent().showHistory());

        telegramSettingsLogout = addTelegramSettingsRow(form, "telegram.logout", R.drawable.ic_telegram_logout,
                false, this::confirmTelegramLogout);
        LinearLayout.LayoutParams logoutParams = (LinearLayout.LayoutParams) telegramSettingsLogout.getLayoutParams();
        logoutParams.topMargin = dp(PlayerAppearance.CONTROL_GAP_DP);
        refreshTelegramSettings();
    }

    private Button addTelegramSettingsRow(LinearLayout parent, String label, int icon,
                                          boolean navigation, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(ui(label));
        button.setTextSize(settings.textSize(15));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setMinimumHeight(dp(PlayerAppearance.MIN_TOUCH_DP));
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            button.setBackgroundResource(ripple.resourceId);
        }
        button.setPaddingRelative(dp(16), dp(8), dp(16), dp(8));
        PlayerAppearance.IconRole iconRole = navigation ? PlayerAppearance.IconRole.NEUTRAL
                : PlayerAppearance.IconRole.WARNING;
        if (!navigation) button.setTextColor(iconRole.tint(this));
        android.graphics.drawable.Drawable leading = sizedDrawable(this, icon, dp(20));
        if (leading != null) leading.setTintList(iconRole.tint(this));
        android.graphics.drawable.Drawable trailing = null;
        if (navigation) {
            trailing = sizedDrawable(this, R.drawable.ic_home_chevron, dp(16));
            if (trailing != null) {
                trailing.setAutoMirrored(true);
                trailing.setTintList(PlayerAppearance.controlIconTint(this));
            }
        }
        button.setCompoundDrawablesRelative(leading, null, trailing, null);
        button.setCompoundDrawablePadding(dp(12));
        button.setOnClickListener(view -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }

    private void loadTelegramSettingsProfile(TdJsonTelegramSessionClient client) {
        LinearLayout profile = telegramSettingsProfile;
        Button pageAction = telegramSettingsAction;
        telegramProfileClient = client;
        TelegramProfileView.load(this, client, profile, telegramSettingsAvatar, settings,
                () -> !destroyed && telegramSettingsAction == pageAction && telegramSession == client
                        && telegramSettingsProfile == profile && isTelegramConnected() && !telegramLogoutPending,
                () -> loadTelegramSettingsProfile(client));
    }
    private void handleTelegramSettingsAction() {
        if (telegramRequestPending) return;
        if (telegramSession != null
                && telegramSession.authorizationState() == TelegramAuthorizationFlow.State.CLOSED) {
            telegramSession = null;
            restoreTelegramSession();
            if (telegramSession != null) return;
        }
        showTelegramAccount();
    }

    private void showBuildSettings(AppBuildInfo build, boolean fromHome) {
        LinearLayout form = form();
        form.setPadding(dp(20), dp(12), dp(20), dp(20));
        LinearLayout identity = row(form);
        identity.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView logo = new android.widget.ImageView(this);
        logo.setImageResource(R.drawable.ic_home_logo);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        logoParams.setMarginEnd(dp(12));
        identity.addView(logo, logoParams);

        LinearLayout identityText = column();
        identity.addView(identityText, new LinearLayout.LayoutParams(0, -2, 1));
        TextView name = new TextView(this);
        name.setText(R.string.app_name);
        name.setTextSize(settings.textSize(20));
        name.setTypeface(null, Typeface.BOLD);
        name.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorPrimary));
        identityText.addView(name);
        TextView version = new TextView(this);
        version.setText(build.versionSummary);
        version.setTextSize(settings.textSize(14));
        version.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorSecondary));
        identityText.addView(version);

        LinearLayout updateCard = column();
        updateCard.setPadding(dp(16), dp(4), dp(16), dp(16));
        PlayerAppearance.styleSurface(updateCard,
                PlayerAppearance.color(this, android.R.attr.colorBackgroundFloating), false);
        LinearLayout.LayoutParams updateParams = new LinearLayout.LayoutParams(-1, -2);
        updateParams.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        form.addView(updateCard, updateParams);
        settingsHeading(updateCard, ui("updates.section"));
        addBuildDetail(updateCard, ui("updates.channel"),
                appUpdates.channel(), false);
        android.widget.CheckBox automatic = new android.widget.CheckBox(this);
        automatic.setText(ui("updates.automatic"));
        automatic.setButtonTintList(PlayerAppearance.controlIconTint(this));
        automatic.setTextSize(settings.textSize(14));
        automatic.setMinHeight(dp(48));
        automatic.setChecked(appUpdates.automatic());
        automatic.setOnCheckedChangeListener((view, enabled) -> appUpdates.setAutomatic(enabled));
        updateCard.addView(automatic);

        Button check = new Button(this);
        check.setText(ui("settings.update"));
        check.setAllCaps(false);
        PlayerAppearance.styleButton(check, PlayerAppearance.ButtonRole.PRIMARY, settings);
        check.setMinHeight(dp(48));
        LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(-1, -2);
        checkParams.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        updateCard.addView(check, checkParams);

        TextView updateStatus = new TextView(this);
        updateStatus.setTextSize(settings.textSize(14));
        updateStatus.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorSecondary));
        updateStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        updateStatus.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        updateCard.addView(updateStatus, statusParams);
        Button releaseLink = new Button(this);
        releaseLink.setText(ui("updates.view_release"));
        releaseLink.setAllCaps(false);
        PlayerAppearance.styleButton(releaseLink, PlayerAppearance.ButtonRole.SECONDARY, settings);
        releaseLink.setMinHeight(dp(48));
        releaseLink.setVisibility(View.GONE);
        LinearLayout.LayoutParams releaseParams = new LinearLayout.LayoutParams(-1, -2);
        releaseParams.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        updateCard.addView(releaseLink, releaseParams);
        Button recheck = new Button(this);
        recheck.setText(ui("common.check_again"));
        recheck.setAllCaps(false);
        PlayerAppearance.styleButton(recheck, PlayerAppearance.ButtonRole.SECONDARY, settings);
        recheck.setMinHeight(dp(48));
        recheck.setVisibility(View.GONE);
        LinearLayout.LayoutParams recheckParams = new LinearLayout.LayoutParams(-1, -2);
        recheckParams.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        updateCard.addView(recheck, recheckParams);
        View.OnClickListener checkAgain = view -> appUpdates.checkManually((message, releaseUrl, available) -> {
            boolean actionable = available != null && available.run != null;
            check.setText(actionable ? (available.ready ? available.action : ui("updates.update")) : ui("settings.update"));
            check.setOnClickListener(actionable ? ignored -> appUpdates.showAvailable(available)
                    : null);
            recheck.setVisibility(actionable ? View.VISIBLE : View.GONE);
            updateStatus.setText(message);
            updateStatus.setVisibility(View.VISIBLE);
            releaseLink.setVisibility(releaseUrl == null ? View.GONE : View.VISIBLE);
            releaseLink.setOnClickListener(releaseUrl == null ? null : ignored -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(releaseUrl)));
                } catch (android.content.ActivityNotFoundException error) {
                    android.widget.Toast.makeText(this, ui("updates.release_page_failed"),
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            });
            if (!actionable) check.setOnClickListener(ignored -> recheck.performClick());
        });
        recheck.setOnClickListener(checkAgain);
        check.setOnClickListener(checkAgain);

        LinearLayout card = column();
        card.setPadding(dp(16), dp(4), dp(16), dp(16));
        PlayerAppearance.styleSurface(card,
                PlayerAppearance.color(this, android.R.attr.colorBackgroundFloating), false);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        form.addView(card, cardParams);
        Button expand = new Button(this);
        String detailsLabel = ui("updates.build_details", "variant", build.variant);
        expand.setText(getString(R.string.build_details_collapsed, detailsLabel));
        expand.setAllCaps(false);
        expand.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        PlayerAppearance.styleButton(expand, PlayerAppearance.ButtonRole.SECONDARY, settings);
        expand.setMinHeight(dp(48));
        card.addView(expand, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout details = column();
        details.setVisibility(View.GONE);
        card.addView(details, new LinearLayout.LayoutParams(-1, -2));
        expand.setOnClickListener(view -> {
            boolean expanded = details.getVisibility() != View.VISIBLE;
            details.setVisibility(expanded ? View.VISIBLE : View.GONE);
            expand.setText(getString(expanded ? R.string.build_details_expanded : R.string.build_details_collapsed, detailsLabel));
        });
        addBuildDetail(details, ui("updates.android_package"), build.packageName, true);
        addBuildDetail(details, ui("updates.build_variant"), build.variant, false);
        addBuildDetail(details, ui("updates.build_commit"), build.shortCommit, true);
        addBuildDetail(details, ui("updates.source_state"), build.sourceState, false);

        android.widget.ImageButton copy = new android.widget.ImageButton(this);
        copy.setImageResource(R.drawable.ic_control_copy);
        copy.setImageTintList(PlayerAppearance.controlIconTint(this));
        android.util.TypedValue selectable = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)) {
            copy.setBackgroundResource(selectable.resourceId);
        }
        copy.setContentDescription(ui("updates.copy_build"));
        copy.setTooltipText(ui("updates.copy_build"));
        copy.setOnClickListener(view -> {
            if (build.copy(this)) {
                android.widget.Toast.makeText(this, ui("updates.build_copied"),
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(dp(48), dp(48));
        copyParams.gravity = Gravity.END;
        copyParams.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        details.addView(copy, copyParams);

        if (!appUpdates.fromPlay()) {
            addAuthorSupportEntry(form, () -> showBuildSettings(build, fromHome));
        }
        settingsPage(ui("settings.about"), form, !fromHome);
    }

    private void addAuthorSupportEntry(LinearLayout form, Runnable back) {
        java.util.Properties recipient = new java.util.Properties();
        try (java.io.Reader input = new java.io.InputStreamReader(
                getAssets().open("author-support/recipient.properties"),
                java.nio.charset.StandardCharsets.UTF_8)) {
            recipient.load(input);
        } catch (java.io.IOException | IllegalArgumentException error) {
            return;
        }
        String bank = recipient.getProperty("bank", "").trim();
        String name = recipient.getProperty("name", "").trim();
        String account = recipient.getProperty("account", "").trim();
        if (bank.isEmpty() || name.isEmpty() || !account.matches("[0-9]+")) return;
        settingsEntry(form, R.drawable.ic_control_info, ui("settings.support"),
                ui("support.transfer_summary"),
                () -> showAuthorSupport(back, bank, name, account));
    }

    private void showAuthorSupport(Runnable back, String bank, String name, String account) {
        LinearLayout form = column();
        int inset = dp(PlayerAppearance.HORIZONTAL_INSET_DP);
        form.setPadding(inset, inset, inset, inset);
        TextView intro = new TextView(this);
        intro.setTextSize(settings.textSize(15));
        intro.setText(ui("support.intro"));
        form.addView(intro);

        try (java.io.InputStream input = getAssets().open("author-support/vietqr.jpg")) {
            android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeStream(input);
            if (bitmap != null) {
                ImageView qr = new ImageView(this);
                qr.setImageBitmap(bitmap);
                qr.setAdjustViewBounds(true);
                qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
                qr.setContentDescription(ui("support.qr_a11y"));
                int availableWidth = dp(getResources().getConfiguration().screenWidthDp) - 2 * inset;
                int qrWidth = Math.min(dp(224), availableWidth);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        qrWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
                params.gravity = Gravity.CENTER_HORIZONTAL;
                params.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
                form.addView(qr, params);
            }
        } catch (java.io.IOException ignored) {
            // The recipient details also support manual bank transfers.
        }

        addBuildDetail(form, ui("support.bank"), bank, false);
        addBuildDetail(form, ui("support.recipient"), name, false);
        addBuildDetail(form, ui("support.account"), account, true);
        compactButton(form, ui("support.copy_account"), () -> {
            android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
            if (clipboard == null) return;
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(ui("support.account"), account));
            if (android.os.Build.VERSION.SDK_INT < 33) {
                android.widget.Toast.makeText(this, ui("support.account_copied"),
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        });
        settingsPage(ui("settings.support"), form, true);
        settingsParent = back;
    }

    private void addBuildDetail(LinearLayout card, String label, String value, boolean monospace) {
        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextSize(settings.textSize(13));
        labelView.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorSecondary));
        labelView.setPadding(0, dp(10), 0, dp(2));
        card.addView(labelView);

        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setTextSize(settings.textSize(15));
        valueView.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorPrimary));
        if (monospace) valueView.setTypeface(Typeface.MONOSPACE);
        valueView.setTextIsSelectable(true);
        card.addView(valueView, new LinearLayout.LayoutParams(-1, -2));
    }

    private void refreshTelegramSettings() {
        if (telegramSettingsAction != null) {
            TelegramAuthorizationFlow.State state = telegramSession == null
                    ? TelegramAuthorizationFlow.State.UNAVAILABLE : telegramSession.authorizationState();
            boolean connected = isTelegramConnected();
            if (!connected || telegramLogoutPending) {
                telegramProfileClient = null;
                telegramSettingsProfile.removeAllViews();
                telegramSettingsAvatar.setVisibility(View.GONE);
            } else if (telegramSession instanceof TdJsonTelegramSessionClient
                    && telegramProfileClient != telegramSession) {
                loadTelegramSettingsProfile((TdJsonTelegramSessionClient) telegramSession);
            }
            String description = ui("telegram.connect_download_help");
            String action = ui("telegram.connect_account");
            boolean pending = telegramRequestPending || telegramLogoutPending;
            if (pending) {
                description = ui("telegram.awaiting_response");
            } else if (state == TelegramAuthorizationFlow.State.CLOSED) {
                description = ui("telegram.session_closed");
                action = ui("common.retry");
            } else if (telegramConnectionError != null || state == TelegramAuthorizationFlow.State.EMAIL_REQUIRED
                    || state == TelegramAuthorizationFlow.State.EMAIL_CODE_REQUIRED
                    || state == TelegramAuthorizationFlow.State.REGISTRATION_REQUIRED
                    || state == TelegramAuthorizationFlow.State.QR_CONFIRMATION_REQUIRED) {
                description = telegramConnectionError != null ? telegramConnectionError
                        : ui("telegram.unsupported_auth");
                action = ui("telegram.check_config");
            } else if (state == TelegramAuthorizationFlow.State.PHONE_REQUIRED
                    || state == TelegramAuthorizationFlow.State.CODE_REQUIRED
                    || state == TelegramAuthorizationFlow.State.PASSWORD_REQUIRED) {
                description = ui("telegram.verify_help");
                action = ui("telegram.verify_continue");
            }
            String summary = telegramSummary();
            int dotColor = connected && !pending ? PlayerAppearance.color(this, R.attr.playerIconSuccess)
                    : PlayerAppearance.color(this, android.R.attr.textColorSecondary);
            SpannableString statusLabel = new SpannableString("●  " + summary);
            statusLabel.setSpan(new ForegroundColorSpan(dotColor), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            telegramSettingsStatus.setText(statusLabel);
            telegramSettingsStatus.setContentDescription(summary);
            telegramSettingsDescription.setText(displayFailure(description));
            telegramSettingsDescription.setVisibility(connected && !pending ? View.GONE : View.VISIBLE);
            telegramSettingsProgress.setVisibility(pending ? View.VISIBLE : View.GONE);
            telegramSettingsAction.setVisibility(pending || connected ? View.GONE : View.VISIBLE);
            telegramSettingsLogout.setEnabled(!pending);
            telegramSettingsLogout.setText(telegramLogoutPending ? ui("telegram.logging_out") : ui("telegram.logout"));
            telegramSettingsLogout.setVisibility(
                    connected || telegramLogoutPending ? View.VISIBLE : View.GONE);
            telegramSettingsAction.setText(action);
            PlayerAppearance.styleButton(telegramSettingsAction, true, settings);
        }
    }

    private String telegramSummary() {
        if (telegramLogoutPending) return ui("telegram.logging_out");
        if (telegramRequestPending) {
            return isTelegramConnected() || lastTelegramState == TelegramAuthorizationFlow.State.LOGGING_OUT
                    ? ui("telegram.logging_out") : ui("telegram.status_authenticating");
        }
        if (telegramConnectionError != null) return ui("telegram.status_error");
        return isTelegramConnected() ? ui("telegram.status_connected") : ui("telegram.status_disconnected");
    }

    private boolean isTelegramConnected() {
        return telegramSession != null && telegramSession.authorizationState() == TelegramAuthorizationFlow.State.READY;
    }

    TextView createSubtitleView() {
        TextView caption = new TextView(this);
        caption.setGravity(Gravity.CENTER);
        caption.setPadding(dp(8), dp(4), dp(8), dp(4));
        styleSubtitle(caption, settings.subtitleSize, settings.subtitleColor,
                settings.subtitleBackground, settings.subtitleOpacity);
        return caption;
    }

    private void styleSubtitle(TextView caption, int size, AppSettings.SubtitleColor textColor,
                               AppSettings.SubtitleBackground background, int opacity) {
        caption.setTextSize(size);
        caption.setTextColor(textColor.argb);
        caption.setBackgroundColor(background.withOpacity(opacity));
    }

    private void styleLanguagePicker(Spinner picker) {
        ViewGroup form = (ViewGroup) picker.getParent();
        int index = form.indexOfChild(picker);
        form.removeViewAt(index);
        FrameLayout surface = new FrameLayout(this);
        PlayerAppearance.styleSurface(surface,
                PlayerAppearance.color(this, android.R.attr.colorBackgroundFloating), false);
        surface.addView(picker, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(4), 0, dp(8));
        form.addView(surface, index, params);
    }

    private void showLanguageSettings() {
        LinearLayout form = form();
        List<String> codes = targetLanguages();
        settingsHeading(form, ui("settings.language"));
        List<String> speechLanguages = recognitionLanguages();
        speechLanguages.add(0, "auto");
        Spinner source = languages(form, ui("settings.speech_language"), speechLanguages, settings.sourceLanguage);
        styleLanguagePicker(source);
        addLabel(form, ui("settings.for_transcript"));
        Spinner target = languages(form, ui("settings.translate_into"), codes, settings.targetLanguage);
        styleLanguagePicker(target);
        android.content.SharedPreferences ml = TranslationFallback.prefs(this);
        android.widget.CheckBox backup = new android.widget.CheckBox(this);
        backup.setText(ui("ml.enable"));
        backup.setChecked(ml.getBoolean("mlFallback", true));
        form.addView(backup);
        android.widget.CheckBox download = new android.widget.CheckBox(this);
        download.setText(ui("ml.auto"));
        download.setChecked(ml.getBoolean("mlAutoDownload", false));
        download.setEnabled(backup.isChecked());
        backup.setOnCheckedChangeListener((button, checked) -> download.setEnabled(checked));
        form.addView(download);

        settingsHeading(form, ui("player.subtitles"));
        List<String> sizes = Arrays.asList("12 sp", "14 sp", "16 sp", "18 sp", "20 sp", "22 sp", "24 sp");
        Spinner size = selection(form, ui("settings.subtitle_size"), sizes, (settings.subtitleSize - 12) / 2);
        styleLanguagePicker(size);
        AppSettings.SubtitleColor[] colors = AppSettings.SubtitleColor.values();
        List<String> colorNames = new ArrayList<>();
        for (AppSettings.SubtitleColor color : colors) colorNames.add(ui(color.label));
        Spinner color = selection(form, ui("settings.subtitle_color"), colorNames, settings.subtitleColor.ordinal(),
                Arrays.stream(colors).mapToInt(value -> value.argb).toArray());
        styleLanguagePicker(color);
        AppSettings.SubtitleBackground[] backgrounds = AppSettings.SubtitleBackground.values();
        List<String> backgroundNames = new ArrayList<>();
        for (AppSettings.SubtitleBackground value : backgrounds) backgroundNames.add(ui(value.label));
        Spinner background = selection(form, ui("settings.subtitle_background"), backgroundNames,
                settings.subtitleBackground.ordinal(), Arrays.stream(backgrounds).mapToInt(value -> value.argb).toArray());
        styleLanguagePicker(background);
        int opacityStep = AppSettings.SUBTITLE_OPACITY_STEP;
        SeekBar opacity = percentageField(form, ui("settings.subtitle_opacity"), settings.subtitleOpacity,
                opacityStep);
        android.widget.CheckBox automatic = new android.widget.CheckBox(this);
        automatic.setText(ui("player.buffer_auto"));
        automatic.setButtonTintList(PlayerAppearance.controlIconTint(this));
        automatic.setChecked(settings.automaticCaptionBuffer);
        form.addView(automatic);
        LinearLayout prebufferForm = column();
        form.addView(prebufferForm, new LinearLayout.LayoutParams(-1, -2));
        List<Integer> seconds = CaptionBufferReadiness.PREBUFFER_SECONDS;
        List<String> durations = new ArrayList<>();
        for (int duration : seconds) {
            durations.add(duration == CaptionBufferReadiness.WHOLE_VIDEO ? ui("player.buffer_whole_video")
                    : ui("player.buffer_seconds", "seconds", String.valueOf(duration)));
        }
        Spinner prebuffer = selection(prebufferForm, ui("player.buffer_before_play"), durations,
                seconds.indexOf(settings.captionPrebufferSeconds));
        styleLanguagePicker(prebuffer);
        Spinner memoryMode = selection(prebufferForm, ui("player.streaming_memory"),
                List.of(ui("player.streaming_memory_auto"), ui("player.streaming_memory_quality")),
                settings.conserveStreamingMemory ? 0 : 1);
        styleLanguagePicker(memoryMode);
        TextView wholeVideoHint = new TextView(this);
        wholeVideoHint.setText(getString(R.string.text_two_lines,
                ui("player.buffer_whole_video_hint"), ui("player.buffer_whole_video_requires_duration")));
        prebufferForm.addView(wholeVideoHint);
        prebufferForm.setVisibility(automatic.isChecked() ? View.VISIBLE : View.GONE);
        settingsHeading(form, ui("common.preview"));
        FrameLayout preview = new FrameLayout(this);
        android.graphics.drawable.GradientDrawable previewBackdrop = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xff252d3a, 0xffd9e0e8});
        previewBackdrop.setCornerRadius(dp(12));
        preview.setBackground(previewBackdrop);
        preview.setPadding(dp(12), dp(16), dp(12), dp(16));
        TextView sample = createSubtitleView();
        sample.setText(ui("settings.subtitle_sample"));
        preview.addView(sample, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        form.addView(preview, new LinearLayout.LayoutParams(-1, -2));

        Button save = settingsEditor(ui("settings.subtitles"), form, () -> {
            String previousTarget = settings.targetLanguage;
            ml.edit().putBoolean("mlFallback", backup.isChecked())
                    .putBoolean("mlAutoDownload", download.isChecked()).apply();
            settings.sourceLanguage = speechLanguages.get(source.getSelectedItemPosition());
            settings.targetLanguage = codes.get(target.getSelectedItemPosition());
            settings.subtitleSize = 12 + 2 * size.getSelectedItemPosition();
            settings.subtitleColor = colors[color.getSelectedItemPosition()];
            settings.subtitleBackground = backgrounds[background.getSelectedItemPosition()];
            settings.subtitleOpacity = opacity.getProgress() * opacityStep;
            settings.captionPrebufferSeconds = seconds.get(prebuffer.getSelectedItemPosition());
            settings.conserveStreamingMemory = memoryMode.getSelectedItemPosition() == 0;
            if (settings.automaticCaptionBuffer != automatic.isChecked()) {
                settings.automaticCaptionBuffer = automatic.isChecked();
                skippedSubtitleMode = false;
                skippedSpeechMode = false;
                speech.stop();
                bufferedSpeech.reset();
                session.captionBuffer.clear();
            }
            styleSubtitle(subtitle, settings.subtitleSize, settings.subtitleColor,
                    settings.subtitleBackground, settings.subtitleOpacity);
            settings.save(this);
            if (!hasVideo && !previousTarget.equals(settings.targetLanguage)) updateResumeVideo();
            updateControls(null);
            showSettings();
            android.widget.Toast.makeText(this, ui("settings.saved"), android.widget.Toast.LENGTH_SHORT).show();
        });
        stylePrimaryButton(save);
        int initialSource = source.getSelectedItemPosition();
        int initialTarget = target.getSelectedItemPosition();
        int initialSize = size.getSelectedItemPosition();
        java.util.function.BooleanSupplier changed = () -> source.getSelectedItemPosition() != initialSource
                || target.getSelectedItemPosition() != initialTarget || size.getSelectedItemPosition() != initialSize
                || color.getSelectedItemPosition() != settings.subtitleColor.ordinal()
                || background.getSelectedItemPosition() != settings.subtitleBackground.ordinal()
                || opacity.getProgress() * opacityStep != settings.subtitleOpacity
                || backup.isChecked() != ml.getBoolean("mlFallback", true)
                || download.isChecked() != ml.getBoolean("mlAutoDownload", false)
                || automatic.isChecked() != settings.automaticCaptionBuffer
                || (memoryMode.getSelectedItemPosition() == 0) != settings.conserveStreamingMemory
                || seconds.get(prebuffer.getSelectedItemPosition()) != settings.captionPrebufferSeconds;
        languageSettingsChanged = changed;
        Runnable refresh = () -> {
            wholeVideoHint.setVisibility(seconds.get(prebuffer.getSelectedItemPosition())
                    == CaptionBufferReadiness.WHOLE_VIDEO ? View.VISIBLE : View.GONE);
            styleSubtitle(sample, 12 + 2 * size.getSelectedItemPosition(),
                    colors[color.getSelectedItemPosition()], backgrounds[background.getSelectedItemPosition()],
                    opacity.getProgress() * opacityStep);
            save.setEnabled(changed.getAsBoolean());
        };
        automatic.setOnCheckedChangeListener((view, checked) -> {
            prebufferForm.setVisibility(checked ? View.VISIBLE : View.GONE);
            refresh.run();
        });
        watchSettingsSelection(refresh, source, target, size, color, background, prebuffer, memoryMode);
        opacity.setTag(refresh);
        refresh.run();
    }

    private void showAudioSettings() {
        LinearLayout form = form();
        form.setPadding(dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.GROUP_GAP_DP), dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.GROUP_GAP_DP));
        SeekBar video = volumeField(form, ui("settings.video_volume"), settings.sourceVolume);
        LinearLayout voiceGroup = column();
        LinearLayout.LayoutParams voiceParams = new LinearLayout.LayoutParams(-1, -2);
        voiceParams.topMargin = dp(PlayerAppearance.GROUP_GAP_DP);
        form.addView(voiceGroup, voiceParams);
        SeekBar voice = volumeField(voiceGroup, ui("player.voice_volume"), settings.dubbingVolume);
        TextView previewStatus = new TextView(this);
        previewStatus.setTextSize(settings.textSize(12));
        previewStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        previewStatus.setVisibility(View.GONE);
        LinearLayout actions = row(voiceGroup);
        actions.setBaselineAligned(false);
        Button preview = button(actions, ui("settings.preview"), null);
        preview.setOnClickListener(view -> {
            previewStatus.setVisibility(View.GONE);
            if (audioPreview.hasActiveUtterance()) {
                audioPreview.stop();
            } else {
                String language = hasVideo && session.targetLanguage != null
                        ? session.targetLanguage : settings.targetLanguage;
                String code = Locale.forLanguageTag(language).getLanguage();
                audioPreview.preview(voiceSample(code), code, voice.getProgress() / 100f, effectiveVoice(code, true));
            }
            updateAudioPreviewButton(preview);
        });
        PlayerAppearance.styleButton(preview, PlayerAppearance.ButtonRole.ACCENT, settings);
        Button reset = button(actions, ui("settings.reset"), () -> {
            video.setProgress(AppSettings.DEFAULT_SOURCE_VOLUME);
            voice.setProgress(AppSettings.DEFAULT_DUBBING_VOLUME);
        });
        for (Button action : new Button[]{preview, reset}) {
            action.getLayoutParams().height = LinearLayout.LayoutParams.MATCH_PARENT;
            action.setCompoundDrawablePadding(dp(4));
        }
        ((LinearLayout.LayoutParams) reset.getLayoutParams()).weight = 1.25f;
        PlayerAppearance.setLeadingIcon(reset, R.drawable.ic_control_refresh, reset.getTextColors(), 0);
        voiceGroup.addView(previewStatus);

        LinearLayout footer = row(settingsPage(ui("settings.audio"), form, true));
        footer.setPadding(dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.GROUP_GAP_DP), dp(PlayerAppearance.HORIZONTAL_INSET_DP), dp(PlayerAppearance.CONTROL_GAP_DP));
        button(footer, ui("common.cancel"), this::showSettings);
        Button save = button(footer, ui("common.save"), () -> {
            settings.sourceVolume = video.getProgress();
            settings.dubbingVolume = voice.getProgress();
            settings.save(this);
            speech.stop();
            updateControls(null);
            showSettings();
        });
        stylePrimaryButton(save);
        audioSettingsChanged = () -> video.getProgress() != settings.sourceVolume
                || voice.getProgress() != settings.dubbingVolume;
        audioPreview = new CueSpeech(this, message -> {
            previewStatus.setText(message);
            previewStatus.setVisibility(View.VISIBLE);
            updateAudioPreviewButton(preview);
        }, () -> updateAudioPreviewButton(preview));
        updateAudioPreviewButton(preview);
        Runnable refresh = () -> {
            save.setEnabled(audioSettingsChanged.getAsBoolean());
            reset.setEnabled(video.getProgress() != AppSettings.DEFAULT_SOURCE_VOLUME
                    || voice.getProgress() != AppSettings.DEFAULT_DUBBING_VOLUME);
        };
        video.setTag(refresh);
        voice.setTag((Runnable) () -> {
            audioPreview.stop();
            updateAudioPreviewButton(preview);
            previewStatus.setVisibility(View.GONE);
            refresh.run();
        });
        refresh.run();
    }

    private void updateAudioPreviewButton(Button button) {
        boolean active = audioPreview != null && audioPreview.hasActiveUtterance();
        button.setText(active ? ui("settings.stop_preview") : ui("settings.preview"));
        PlayerAppearance.setLeadingIcon(button, active ? R.drawable.ic_control_stop : R.drawable.ic_home_play,
                button.getTextColors(), 0);
    }

    private void clearAudioSettings() {
        audioSettingsChanged = null;
        if (audioPreview != null) {
            audioPreview.close();
            audioPreview = null;
        }
    }
    private List<String> modeLabels() {
        return Arrays.asList(ui("common.off"), ui("transcript.original"), ui("transcript.translated"));
    }

    private CueTimeline.Mode nextMode(boolean voice) {
        if (voice ? skippedSpeechMode : skippedSubtitleMode) return CueTimeline.Mode.OFF;
        return (voice ? read : display).next();
    }

    private void cycleMode(boolean voice) {
        CueTimeline.Mode selected = nextMode(voice);
        String unavailable = "";
        boolean needsTranslation = !settings.automaticCaptionBuffer && selected == CueTimeline.Mode.TRANSLATION
                && !session.cues.isEmpty() && session.cues.stream().noneMatch(TranscriptCue::hasTranslation);
        if (!settings.automaticCaptionBuffer && selected != CueTimeline.Mode.OFF
                && session.cues.isEmpty()) {
            unavailable = ui("recent.no_transcript");
        } else if (needsTranslation) {
            unavailable = ui("player.translation_required");
        } else if (voice) {
            unavailable = speechUnavailable(selected);
        }
        if (voice) {
            skippedSpeechMode = !unavailable.isEmpty();
        } else {
            skippedSubtitleMode = !unavailable.isEmpty();
        }
        if (unavailable.isEmpty()) {
            if (voice) {
                read = selected;
                speech.stop();
                bufferedSpeech.reset();
            } else {
                display = selected;
            }
        } else if (needsTranslation && !session.busy) {
            new PlayerAppearance.DialogBuilder(this, settings)
                    .setMessage(unavailable)
                    .setNegativeButton(ui("common.cancel"), null)
                    .setPositiveButton(ui("transcript.translate"), (dialog, which) -> chooseTranslationLanguage())
                    .show();
        } else {
            android.widget.Toast.makeText(this, unavailable, android.widget.Toast.LENGTH_SHORT).show();
        }
        updateControls(null);
    }

    void labelModeAction(Button button, String next) {
        ViewCompat.replaceAccessibilityAction(button,
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                next == null ? null : ui("player.switch_mode", "mode", next), null);
    }

    private void buildTranscript(LinearLayout root) {
        transcriptPanel = column();
        transcriptPanel.setBackgroundColor(PlayerAppearance.color(this, android.R.attr.colorBackgroundFloating));
        root.addView(transcriptPanel, transcriptPanelLayout(false));
        transcriptPanel.setVisibility(View.GONE);
        LinearLayout transcriptToolbar = row(transcriptPanel);
        int inset = dp(PlayerAppearance.HORIZONTAL_INSET_DP) - dp(TRANSCRIPT_INSET_DP);
        transcriptToolbar.setPaddingRelative(inset, 0, inset, 0);
        transcriptToolbar.setGravity(Gravity.CENTER_VERTICAL);
        transcriptToolbar.setBaselineAligned(false);
        iconButton(transcriptToolbar, R.drawable.ic_file_info_close, ui("transcript.close"), false,
                () -> setTranscriptVisible(false));
        followButton = iconButton(transcriptToolbar, R.drawable.ic_control_follow, ui("transcript.follow"), false,
                this::resumeFollowing);
        improveSource = iconButton(transcriptToolbar, R.drawable.ic_control_improve_source,
                ui("transcript.improve_original"), false, () -> openImprovement(false));
        improveTranslation = iconButton(transcriptToolbar, R.drawable.ic_control_improve_translation,
                ui("transcript.improve_translation"), false, () -> openImprovement(true));
        updateImprovementButtons();
        transcriptTranslationStatus = new TextView(this);
        transcriptTranslationStatus.setTextSize(settings.textSize(12));
        transcriptTranslationStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        transcriptToolbar.addView(transcriptTranslationStatus, new LinearLayout.LayoutParams(0, -2, 1));
        transcriptTranslationStatus.setVisibility(View.GONE);
        transcriptMissing = compactButton(transcriptPanel, ui("transcript.continue_translation"), this::retryMissingTranslations);
        transcriptMissing.setVisibility(View.GONE);
        manualTranslation = iconButton(transcriptToolbar, R.drawable.ic_control_more,
                ui("transcript.manual"), false, this::showManualTranslationMenu);
        improvementStatus = processingLabel(transcriptPanel, "");
        improvementStatus.setTextSize(settings.textSize(12));
        improvementStatus.setPaddingRelative(inset, dp(4), inset, dp(4));
        improvementStatus.setVisibility(View.GONE);
        improvementStatus.setOnClickListener(view -> {
            if (activeImprovement != null && isCurrentImprovement(activeImprovement)) {
                showImprovementDetails(activeImprovement);
            }
        });
        updateTranscriptToolbarVisibility();
        cueList = new ListView(this);
        int listPadding = dp(PlayerAppearance.CONTROL_GAP_DP);
        cueList.setPaddingRelative(listPadding, listPadding, listPadding, listPadding);
        cueAdapter = new CueAdapter();
        cueList.setAdapter(cueAdapter);
        cueList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int state) {
                if (state == SCROLL_STATE_TOUCH_SCROLL) {
                    follow = false;
                    updateTranscriptToolbarVisibility();
                }
            }

            @Override
            public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
        transcriptPanel.addView(cueList, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void selectTranscriptRow(int position) {
        selectedTranscriptRow = position;
        playbackController.seekTo(cueAdapter.startTime(position));
        cueAdapter.notifyDataSetChanged();
    }

    private int activeTranslationRow() {
        if (!hasVideo || !session.busy || session.runningTask != VideoSession.Task.TRANSLATION
                || session.activeTranslationCue == null) return -1;
        return session.cues.indexOf(session.activeTranslationCue);
    }

    private void jumpToActiveTranslation() {
        int row = activeTranslationRow();
        if (row < 0) return;
        follow = false;
        setTranscriptVisible(true);
        updateTranscriptToolbarVisibility();
        highlightedTranslationCue = session.cues.get(row);
        cueList.removeCallbacks(clearTranslationHighlight);
        cueAdapter.notifyDataSetChanged();
        cueList.setSelection(row);
        cueList.postDelayed(clearTranslationHighlight, 1500);
    }

    private void clearTranslationHighlight() {
        highlightedTranslationCue = null;
        cueAdapter.notifyDataSetChanged();
    }

    private void resumeFollowing() {
        follow = true;
        selectedTranscriptRow = -1;
        cueAdapter.notifyDataSetChanged();
        updateTranscriptToolbarVisibility();
        if (activeRow >= 0) cueList.setSelection(activeRow);
    }

    private void updateTranscriptToolbarVisibility() {
        followButton.setSelected(follow);
        manualTranslation.setEnabled(canUseManualTranslation());
        manualTranslation.setContentDescription(ui(settings.automaticCaptionBuffer
                ? "player.buffer_transcript_actions" : "transcript.manual"));

    }

    private boolean canUseManualTranslation() {
        return hasVideo && currentVideo != null && currentVideo.equals(session.videoUri())
                && session.transcriptReview == null && !session.completedCues().isEmpty()
                && canStartImprovement(false);
    }

    private void showManualTranslationMenu() {
        if (!canUseManualTranslation()) return;
        PlayerPopupMenu menu = new PlayerPopupMenu(manualTranslation, settings);
        if (settings.automaticCaptionBuffer) {
            menu.add(ui(session.targetLanguage == null ? "transcript.translate" : "transcript.retranslate"))
                    .setOnMenuItemClickListener(item -> {
                        primaryAction();
                        return true;
                    });
        }
        menu.add(ui("transcript.copy_original")).setOnMenuItemClickListener(item -> {
            copyManualTranscript();
            return true;
        });
        menu.add(ui("transcript.paste_translation")).setOnMenuItemClickListener(item -> {
            showManualTranslationInput(null);
            return true;
        });
        menu.add(ui("transcript.import_txt")).setOnMenuItemClickListener(item -> {
            try {
                manualTranslationPicker.launch(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain"));
            } catch (RuntimeException error) {
                showStatus(ui("common.picker_failed"));
            }
            return true;
        });
        menu.add(ui("transcript.export_original")).setOnMenuItemClickListener(item -> {
            exportManualTranscript();
            return true;
        });
        menu.show();
    }

    private void copyManualTranscript() {
        if (!canUseManualTranslation()) return;
        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null) return;
        List<TranscriptCue> cues = session.completedCues();
        String text = ManualTranscriptTranslation.export(currentVideo.toString(), cues, ui("manual.instruction"));
        try {
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Transcript AI Player", text));
            showStatus(UiText.brief(UiText.label("manual.copied", "count", Integer.toString(cues.size()))));
        } catch (RuntimeException error) {
            showStatus(ui("manual.copy_failed"));
        }
    }

    private void exportManualTranscript() {
        if (!canUseManualTranslation()) return;
        String video = currentVideo.toString();
        String videoName = title.getText().toString();
        List<TranscriptCue> cues = copyManualTranslationCues();
        storageIo.execute(() -> {
            try {
                File file = TranscriptExport.stage(getCacheDir(), videoName, "dich-thu-cong.txt",
                        ManualTranscriptTranslation.export(video, cues, ui("manual.instruction")));
                main.post(() -> {
                    if (destroyed) return;
                    try {
                        openTranscriptDestination(file, "text/plain");
                    } catch (RuntimeException error) {
                        storageMessage(ui("common.save_picker_failed"));
                    }
                });
            } catch (java.io.IOException | RuntimeException error) {
                main.post(() -> {
                    if (!destroyed) storageMessage(ui("manual.export_failed"));
                });
            }
        });
    }

    private List<TranscriptCue> copyManualTranslationCues() {
        List<TranscriptCue> cues = new ArrayList<>();
        for (TranscriptCue cue : session.completedCues()) cues.add(cue.copy());
        return cues;
    }

    private void showManualTranslationInput(Uri document) {
        if (!canUseManualTranslation()) {
            if (document != null) showStatus(ui("manual.open_video"));
            return;
        }
        Uri video = currentVideo;
        long version = session.transcriptVersion();
        String defaultTarget = session.targetLanguage == null ? settings.targetLanguage : session.targetLanguage;
        LinearLayout fields = form();
        List<String> codes = targetLanguages();
        if (!codes.contains(defaultTarget)) codes.add(defaultTarget);
        Spinner language = languages(fields, ui("manual.language"), codes, defaultTarget);
        styleLanguagePicker(language);
        TextView instruction = new TextView(this);
        instruction.setText(document == null
                ? ui("manual.paste_help")
                : ui("manual.file_help"));
        fields.addView(instruction);
        EditText input = new EditText(this);
        input.setHint(ui("manual.full_translation"));
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(5);
        input.setMaxLines(8);
        if (document == null) fields.addView(input);
        AlertDialog.Builder builder = sheet(document == null ? ui("transcript.paste_manual") : ui("transcript.import_from_file"), fields)
                .setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.check"), null);
        if (document == null) builder.setNeutralButton(ui("common.paste"), null);
        AlertDialog dialog = builder.create();
        android.view.Window importWindow = dialog.getWindow();
        if (importWindow != null) {
            importWindow.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        showSheet(dialog);
        if (document == null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
            android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
            android.content.ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getText();
            if (TextUtils.isEmpty(text)) {
                input.setError(ui("manual.clipboard_empty"));
            } else {
                input.setText(text);
            }
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!isCurrentManualTranslation(video, version)) {
                instruction.setText(ui("transcript.manual_stale"));
                return;
            }
            List<TranscriptCue> cues = copyManualTranslationCues();
            String pasted = document == null ? input.getText().toString() : null;
            String target = codes.get(language.getSelectedItemPosition());
            Button check = (Button) view;
            Button paste = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            setManualTranslationChecking(check, paste, input, language, true);
            storageIo.execute(() -> {
                try {
                    String text = document == null ? pasted : readManualTranslation(document);
                    ManualTranscriptTranslation.Validation result =
                            ManualTranscriptTranslation.validate(text, video.toString(), cues);
                    String[] rows = result.errors.isEmpty() ? new String[cues.size()]
                            : result.errors.stream().map(this::displayFailure).toArray(String[]::new);
                    int replaced = 0;
                    if (result.errors.isEmpty()) {
                        for (int index = 0; index < cues.size(); index++) {
                            TranscriptCue cue = cues.get(index);
                            if (cue.hasTranslation()) replaced++;
                            rows[index] = ManualTranscriptTranslation.range(cue) + "\n" + ui("transcript.original")
                                    + ": " + cue.sourceText + "\n" + ui("transcript.translated")
                                    + ": " + result.translations.get(index);
                        }
                    }
                    String summary = ui("manual.valid_count", "valid", Integer.toString(result.validCount))
                            .replace("{total}", Integer.toString(cues.size()))
                            + (replaced == 0 ? "" : " · " + ui("manual.replace_count", "count", Integer.toString(replaced)));
                    main.post(() -> {
                        if (destroyed || !dialog.isShowing()) return;
                        setManualTranslationChecking(check, paste, input, language, false);
                        if (!isCurrentManualTranslation(video, version)) {
                            instruction.setText(ui("transcript.manual_stale"));
                        } else if (!result.errors.isEmpty()) {
                            PlayerAppearance.showDialog(new PlayerAppearance.DialogBuilder(this, settings)
                                    .setTitle(summary).setItems(rows, null)
                                    .setPositiveButton(ui("common.back"), null).create(), settings);
                        } else {
                            showManualTranslationPreview(dialog, video, version, target, cues,
                                    result.translations, summary, rows);
                        }
                    });
                } catch (java.io.IOException | SecurityException error) {
                    main.post(() -> {
                        if (destroyed || !dialog.isShowing()) return;
                        setManualTranslationChecking(check, paste, input, language, false);
                        instruction.setText(ui("manual.read_failed"));
                    });
                }
            });
        });
    }

    private void setManualTranslationChecking(Button check, Button paste, EditText input, Spinner language,
                                              boolean checking) {
        check.setEnabled(!checking);
        check.setText(checking ? ui("models.checking") : ui("common.check"));
        if (paste != null) paste.setEnabled(!checking);
        input.setEnabled(!checking);
        language.setEnabled(!checking);
    }

    private String readManualTranslation(Uri document) throws java.io.IOException {
        java.io.InputStream stream = getContentResolver().openInputStream(document);
        if (stream == null) throw new java.io.IOException("Document stream unavailable");
        try (java.io.Reader reader = new java.io.InputStreamReader(stream,
                java.nio.charset.StandardCharsets.UTF_8.newDecoder())) {
            StringBuilder text = new StringBuilder();
            char[] buffer = new char[8192];
            int count;
            while ((count = reader.read(buffer)) != -1) text.append(buffer, 0, count);
            return text.toString();
        }
    }

    private boolean isCurrentManualTranslation(Uri video, long version) {
        return canUseManualTranslation() && video.equals(currentVideo) && version == session.transcriptVersion();
    }

    private void showManualTranslationPreview(AlertDialog input, Uri video, long version, String target,
                                              List<TranscriptCue> cues, List<String> translations,
                                              String summary, String[] rows) {
        AlertDialog preview = new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(summary)
                .setItems(rows, null)
                .setNegativeButton(ui("common.back"), null)
                .setPositiveButton(ui("common.apply"), null).create();
        PlayerAppearance.showDialog(preview, settings);
        preview.getListView().setOnItemClickListener((list, view, index, id) -> {
            if (isCurrentManualTranslation(video, version)) playImprovementCue(preview, cues.get(index));
        });
        preview.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!isCurrentManualTranslation(video, version)
                    || !session.applyManualTranslation(version, target, translations)) {
                preview.dismiss();
                showStatus(ui("manual.apply_failed"));
                return;
            }
            preview.dismiss();
            input.dismiss();
        });
    }


    private boolean improvementRunning(boolean translation) {
        return activeImprovement != null && activeImprovement.translation == translation
                && activeImprovement.running() && isCurrentImprovement(activeImprovement);
    }

    private boolean canStartImprovement(boolean translation) {
        return !session.busy && (activeImprovement == null || !activeImprovement.running())
                && (translation ? session.cues.stream().anyMatch(TranscriptCue::hasTranslation)
                        : !session.cues.isEmpty());
    }

    private void updateImprovementButtons() {
        if (improveSource == null || improveTranslation == null) return;
        improveSource.setEnabled(improvementRunning(false) || canStartImprovement(false));
        improveTranslation.setEnabled(improvementRunning(true) || canStartImprovement(true));
    }

    private void openImprovement(boolean translation) {
        ImprovementReview saved = savedImprovement((translation ? "translation:" : "source:") + session.videoUri());
        if (saved != null && isCurrentImprovement(saved)
                && (saved.running() || canStartImprovement(translation))) {
            showImprovementDetails(saved);
        } else if (canStartImprovement(translation)) {
            configureImprovement(translation);
        }
    }

    private void configureImprovement(boolean translation) {
        String title = ui(translation ? "transcript.improve_translation" : "transcript.improve_original");
        String language = translation ? session.targetLanguage : session.sourceLanguage;
        String legacyKey = (translation ? "translation_corrections_" : "source_corrections_") + language;
        String key = legacyKey + "_" + session.videoUri();
        long version = session.transcriptVersion();
        LinearLayout content = form();
        String unavailable = improvementModelUnavailable();
        Task task = translation ? Task.TRANSLATED : Task.ORIGINAL;
        List<String> keys = enhancementKeys();
        keys.remove("");
        if (unavailable != null || keys.isEmpty()) {
            AlertDialog.Builder missing = new PlayerAppearance.DialogBuilder(this, settings)
                    .setTitle(title).setMessage(unavailable == null ? ui("review.model_required") : unavailable)
                    .setNegativeButton(ui("common.close"), null);
            if (unavailable == null) missing.setPositiveButton(ui("models.qwen_catalog"),
                    (dialog, which) -> showImprovementCatalog(work.models));
            showSheet(missing);
            return;
        }
        String source = session.sourceLanguage;
        String sourceLabel = source == null || source.isEmpty() || "auto".equals(source)
                ? ui("common.auto") : languageName(source);
        processingLabel(content, sourceLabel + (translation && language != null && !language.isEmpty()
                ? " → " + languageName(language) : ""));
        ModelPicker picker = new ModelPicker(content, ui("models.improvement"), task, keys,
                work.models.defaults.index(task, keys, 0));
        android.widget.CheckBox remember = defaultCheck(content);
        processingLabel(content, ui("review.rules_model_help"));
        AppSettings.QwenProcessor[] processors = AppSettings.QwenProcessor.values();
        List<String> processorLabels = new ArrayList<>();
        for (AppSettings.QwenProcessor option : processors) {
            switch (option) {
                case AUTO:
                    processorLabels.add(ui("common.auto"));
                    break;
                case GPU:
                    processorLabels.add(ui("review.prefer_gpu"));
                    break;
                case CPU:
                    processorLabels.add("CPU");
                    break;
            }
        }
        Spinner processor = selection(content, ui("task.processor_preference"),
                processorLabels, settings.qwenProcessor.ordinal());
        processingLabel(content, ui(ContextTranslationClient.isGpuAvailable()
                ? "review.vulkan_available" : "review.vulkan_unavailable"));
        processingLabel(content, translation
                ? ui("review.translation_rules_help") : ui("review.original_rules_help"));
        EditText rules = new EditText(this);
        rules.setHint(ui("review.rules_hint"));
        rules.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        rules.setMaxLines(5);
        rules.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4000)});
        rules.setText(improvementRules(legacyKey));
        content.addView(rules, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog owner = sheet(title, content).setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("review.start"), (dialog, which) -> {
                    if (session.busy || version != session.transcriptVersion()) return;
                    String dictionary = rules.getText().toString().trim();
                    getPreferences(MODE_PRIVATE).edit().putString(key, dictionary).apply();
                    String choice = picker.getSelectedItem();
                    settings.qwenProcessor = processors[processor.getSelectedItemPosition()];
                    settings.save(this);
                    if (remember.isChecked()) saveDefault(task, choice);
                    startImprovement(translation, language, dictionary,
                            work.models.contextModel(choice));
                }).create();
        picker.manageFrom(owner, () -> configureImprovement(translation));
        showSheet(owner);
    }

    private String improvementRules(String key) {
        android.content.SharedPreferences preferences = getPreferences(MODE_PRIVATE);
        return preferences.getString(key + "_" + session.videoUri(), preferences.getString(key, ""));
    }

    private ImprovementReview activeImprovement;
    private static final long IMPROVEMENT_SCAN_TIMEOUT_MS = 15_000;
    private final java.util.concurrent.ExecutorService improvementScanWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> improvementScan;
    private M2mTranslation improvementEngine;
    private ContextTranslationClient improvementModel;
    private Runnable improvementTimeout;
    private TextView improvementStatus;
    private TaskPage improvementDialog;
    private AlertDialog inlineImprovementDialog;
    private ImprovementReview improvementDialogReview;
    private final Runnable improvementClock = this::refreshImprovement;

    private android.content.SharedPreferences improvementReviews() {
        return getSharedPreferences("improvement_reviews", MODE_PRIVATE);
    }

    private String improvementKey(ImprovementReview review) {
        return (review.translation ? "translation:" : "source:") + review.video;
    }

    private ImprovementReview savedImprovement(String key) {
        if (key == null) return null;
        if (activeImprovement != null && key.equals(improvementKey(activeImprovement))) return activeImprovement;
        return ImprovementReview.restore(improvementReviews().getString(key, null));
    }

    private boolean isCurrentImprovement(ImprovementReview review) {
        String language = review.translation ? session.targetLanguage : session.sourceLanguage;
        return session.videoUri() != null && review.video.equals(session.videoUri().toString())
                && review.identity.equals(java.util.Objects.toString(session.identity(), ""))
                && review.language.equals(java.util.Objects.toString(language, ""));
    }

    private void saveImprovement(ImprovementReview review) {
        hasReviews = null;
        if (review.running()) review.elapsed = android.os.SystemClock.elapsedRealtime() - review.started;
        review.updatedAt = System.currentTimeMillis();
        try {
            String key = improvementKey(review);
            improvementReviews().edit().putString(key, review.serialize()).putString("recent", key).remove("dismissed_recent").apply();
        } catch (org.json.JSONException error) {
            android.util.Log.w("AIPlayer", "Cannot save improvement review", error);
        }
    }

    private void startImprovement(boolean translation, String language, String rules, ContextModelStore model) {
        if (activeImprovement != null && activeImprovement.running()) return;
        if (!checkImprovementModel(model, () -> configureImprovement(translation))) return;
        List<TranscriptCue> snapshot = new ArrayList<>();
        for (TranscriptCue cue : session.cues) snapshot.add(cue.copy());
        ImprovementReview review = new ImprovementReview(session.videoUri().toString(),
                java.util.Objects.toString(session.identity(), ""), session.videoName, translation,
                java.util.Objects.toString(language, ""), rules, snapshot.size());
        activeImprovement = review;
        review.started = android.os.SystemClock.elapsedRealtime();
        review.stepStarted = review.started;
        String glossary = session.translationGlossary() + (translation ? "\n" + rules : "");
        saveImprovement(review);
        improvementScan = improvementScanWorker.submit(() -> {
            List<Integer> eligible = new ArrayList<>();
            main.post(() -> {
                if (review != activeImprovement || review.stage != ImprovementReview.Stage.QUEUED) return;
                review.stage = ImprovementReview.Stage.SCAN;
                review.stepStarted = android.os.SystemClock.elapsedRealtime();
                refreshImprovement();
            });
            try {
                TranscriptImprovements.scan(snapshot, translation, review.language, rules, glossary,
                        new TranscriptImprovements.ScanProgress() {
                    @Override public void checking(int index) {
                        main.post(() -> {
                            if (review != activeImprovement || review.stage != ImprovementReview.Stage.SCAN) return;
                            review.current = index;
                            review.currentTime = snapshot.get(index).startMs;
                            review.stepStarted = android.os.SystemClock.elapsedRealtime();
                        });
                    }

                    @Override public void checked(int index, boolean skipped,
                                                  TranscriptImprovements.Suggestion suggestion) {
                        if (!skipped) eligible.add(index);
                        main.post(() -> {
                            if (review != activeImprovement || review.stage != ImprovementReview.Stage.SCAN) return;
                            TranscriptCue cue = snapshot.get(index);
                            review.checked = index + 1;
                            review.stepStarted = android.os.SystemClock.elapsedRealtime();
                            if (skipped) {
                                review.skipped++;
                                if (translation ? cue.translationOrigin == TranscriptCue.TranslationOrigin.MANUAL
                                        : cue.sourceEdited) review.manual++;
                            }
                            if (suggestion != null) review.entries.put(index,
                                    new ImprovementReview.Entry(index, cue, translation, suggestion));
                            if (review.checked % 100 == 0) saveImprovement(review);
                        });
                    }
                });
                main.post(() -> {
                    if (review == activeImprovement && review.stage == ImprovementReview.Stage.SCAN) {
                        if (!eligible.isEmpty() && isCurrentImprovement(review) && !session.busy) {
                            runImprovementModel(review, model, eligible);
                        } else {
                            finishImprovement(review, !eligible.isEmpty());
                        }
                    }
                });
            } catch (RuntimeException | StackOverflowError | LinkageError error) {
                android.util.Log.w("AIPlayer", "Transcript review failed", error);
                main.post(() -> {
                    if (review != activeImprovement || review.stage != ImprovementReview.Stage.SCAN) return;
                    Throwable cause = error instanceof ExceptionInInitializerError && error.getCause() != null
                            ? error.getCause() : error;
                    String errorName = cause.getClass().getSimpleName();
                    review.error = review.current < 0 ? ui("review.failure_prepare", "error", errorName)
                            : ui("review.failure_at", "number", Integer.toString(review.current + 1))
                                    .replace("{error}", errorName);
                    finishImprovement(review, ImprovementReview.Stage.FAILED);
                });
            }
        });
        showImprovementDetails(review);
        refreshImprovement();
    }

    private String improvementModelUnavailable() {
        if (!ContextModelStore.supported()) return ui("models.requires_arm64");
        return ContextTranslationClient.isBackendAvailable() ? null : ui("models.qwen_runtime_missing");
    }

    private boolean checkImprovementModel(ContextModelStore model, Runnable back) {
        String unavailable = improvementModelUnavailable();
        if (unavailable == null && model.installed()
                && !(work.models.contextPending() && work.models.contextOperationModel == model)) return true;
        PlayerAppearance.DialogBuilder dialog = new PlayerAppearance.DialogBuilder(this, settings);
        dialog.setTitle(model.name)
                .setMessage(unavailable == null ? ui("review.model_required") : unavailable)
                .setNegativeButton(ui("common.close"), null);
        if (unavailable == null) {
            dialog.setPositiveButton(ui("models.manage"), (window, which) -> showModels(ModelTab.IMPROVEMENT, back));
        }
        showSheet(dialog);
        return false;
    }

    private void chooseImprovementModel(ImprovementReview review, List<Integer> indices) {
        LinearLayout content = form();
        List<String> keys = enhancementKeys();
        keys.remove("");
        if (keys.isEmpty()) {
            configureImprovement(review.translation);
            return;
        }
        Task task = review.translation ? Task.TRANSLATED : Task.ORIGINAL;
        ModelPicker models = new ModelPicker(content, ui("models.improvement"), task, keys,
                work.models.defaults.index(task, keys, 0));
        processingLabel(content, ui("review.selected", "count", Integer.toString(indices.size())));
        AlertDialog owner = sheet(ui("transcript.review_model"), content).setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.start"), (dialog, which) -> {
                    ContextModelStore model = work.models.contextModel(models.getSelectedItem());
                    if (checkImprovementModel(model, () -> showImprovementDetails(review))) {
                        runImprovementModel(review, model, indices);
                    }
                }).create();
        models.manageFrom(owner, () -> showImprovementDetails(review));
        showSheet(owner);
    }

    private void runImprovementModel(ImprovementReview review, ContextModelStore model, List<Integer> indices) {
        if (!isCurrentImprovement(review) || session.busy
                || (activeImprovement != null && activeImprovement.running()
                    && (activeImprovement != review || review.stage != ImprovementReview.Stage.SCAN))) return;
        if (isSystemMemoryLow()) {
            session.captionBuffer.releaseIdleTranslation();
            if (telegramContent != null) telegramContent.trimMemory();
        }
        String snapshotId = ModelImprovement.snapshotId(session.cues, session.sourceLanguage);
        if (!review.remaining.isEmpty() && !review.snapshotId.equals(snapshotId)) {
            showStatus(ui("review.changed_restart"));
            return;
        }
        if (improvementList != null && improvementList.review == review) {
            improvementList.dialog.dismiss();
            improvementList = null;
        }
        List<TranscriptCue> snapshot = new ArrayList<>();
        for (TranscriptCue cue : session.cues) snapshot.add(cue.copy());
        List<ImprovementReview.Entry> queue = new ArrayList<>();
        for (int index : indices) {
            if (index < 0 || index >= snapshot.size()) continue;
            TranscriptCue cue = snapshot.get(index);
            ImprovementReview.Entry entry = review.entries.get(index);
            if (entry != null && !entry.matches(snapshot)) continue;
            if (!TranscriptImprovements.eligible(cue, review.translation)) continue;
            queue.add(entry == null ? new ImprovementReview.Entry(index, cue, review.translation, null) : entry);
        }
        if (queue.isEmpty()) {
            if (review.running()) finishImprovement(review, false);
            return;
        }
        boolean resuming = !review.remaining.isEmpty();
        if (!review.running()) review.started = android.os.SystemClock.elapsedRealtime()
                - (resuming ? review.elapsed : 0);
        review.remaining.clear();
        for (ImprovementReview.Entry entry : queue) review.remaining.add(entry.index);
        review.snapshotId = snapshotId;
        activeImprovement = review;
        review.stage = ImprovementReview.Stage.PREPARE;
        review.completed = resuming ? Math.max(0, review.batchSize - queue.size()) : 0;
        review.completedTime = 0;
        review.timedSamples = 0;
        review.batchSize = review.completed + queue.size();
        review.stepStarted = android.os.SystemClock.elapsedRealtime();
        review.error = "";
        review.modelLabel = model.name;
        review.backendUsed = "";
        String sourceLanguage = session.sourceLanguage;
        String glossary = session.translationGlossary();
        ContextTranslationClient engine = new ContextTranslationClient(model, "", settings.qwenProcessor);
        improvementModel = engine;
        if (!work.startReviewService(review, () -> finishImprovement(review, true))) {
            showStatus(ui("task.background_failed"));
        }
        saveImprovement(review);
        showImprovementDetails(review);
        refreshImprovement();
        watchImprovement(review, () -> {
            review.error = ui("review.model_timeout");
            finishImprovement(review, ImprovementReview.Stage.FAILED);
        });
        String instructions = ModelImprovement.instructions(review.translation, interfaceLanguages.selected().id);
        improvementScan = improvementScanWorker.submit(() -> {
            try {
                String terms = ModelImprovement.recurringTerms(snapshot);
                int consecutiveErrors = 0;
                boolean compact = false;
                android.os.PowerManager power = getSystemService(android.os.PowerManager.class);
                for (ImprovementReview.Entry entry : queue) {
                    if (Thread.currentThread().isInterrupted()) return;
                    main.post(() -> {
                        if (improvementModel != engine) return;
                        review.current = entry.index;
                        review.currentTime = entry.time;
                        review.stepStarted = android.os.SystemClock.elapsedRealtime();
                    });
                    long begin = android.os.SystemClock.elapsedRealtime();
                    TranscriptImprovements.Suggestion result = null;
                    Throwable cause = null;
                    for (int attempt = 0; attempt < 2; attempt++) {
                        if (Thread.currentThread().isInterrupted()) return;
                        if (android.os.Build.VERSION.SDK_INT >= 29 && power != null
                                && power.getCurrentThermalStatus() >= android.os.PowerManager.THERMAL_STATUS_SEVERE) {
                            main.post(() -> {
                                if (improvementModel != engine) return;
                                review.error = ui("review.thermal_pause");
                                finishImprovement(review, true);
                            });
                            return;
                        }
                        try {
                            org.json.JSONObject input = ModelImprovement.input(snapshot, entry, review,
                                    sourceLanguage, glossary, terms);
                            if (compact) ModelImprovement.simplifyRetry(input);
                            result = ModelImprovement.proposal(entry, com.google.android.gms.tasks.Tasks.await(
                                    engine.reviewCue(instructions, input)));
                            cause = null;
                            break;
                        } catch (java.util.concurrent.ExecutionException | org.json.JSONException failure) {
                            cause = failure.getCause() == null ? failure : failure.getCause();
                            android.util.Log.w("AIPlayer", "Review failed at cue " + entry.index, failure);
                            if (review.translation) continue;
                            if (compact || !(cause instanceof java.net.SocketTimeoutException
                                    || cause instanceof org.json.JSONException)) break;
                            compact = true;
                        }
                    }
                    Throwable problem = cause;
                    boolean failed = problem != null;
                    consecutiveErrors = failed ? consecutiveErrors + 1 : 0;
                    boolean stopEarly = !review.translation && consecutiveErrors >= 2;
                    TranscriptImprovements.Suggestion suggestion = result;
                    long duration = android.os.SystemClock.elapsedRealtime() - begin;
                    main.post(() -> {
                        if (improvementModel != engine) return;
                        review.stage = ImprovementReview.Stage.GENERATE;
                        review.backendUsed = engine.processorLabel();
                        review.completed++;
                        review.completedTime += duration;
                        if (work.backgroundReview == review && review.completed % 3 == 0) VideoWorkService.refresh();
                        review.timedSamples++;
                        if (!isCurrentImprovement(review)) {
                            finishImprovement(review, true);
                            return;
                        }
                        if (failed) {
                            entry.error = problem instanceof java.net.SocketTimeoutException
                                    ? ui("review.model_timeout")
                                    : ui("review.failure_at", "number", Integer.toString(entry.index + 1),
                                            "error", problem.getClass().getSimpleName());
                            review.entries.put(entry.index, entry);
                        } else {
                            review.remaining.remove(entry.index);
                            entry.error = "";
                        }
                        if (suggestion != null && entry.matches(session.cues)) {
                            review.entries.put(entry.index, new ImprovementReview.Entry(entry.index,
                                    snapshot.get(entry.index), review.translation, suggestion));
                        }
                        if (stopEarly) {
                            review.error = entry.error;
                            finishImprovement(review, ImprovementReview.Stage.FAILED);
                            return;
                        }
                        if (review.completed % 5 == 0 || review.completed == 1) saveImprovement(review);
                        watchImprovement(review, () -> {
                            review.error = ui("review.model_timeout");
                            finishImprovement(review, ImprovementReview.Stage.FAILED);
                        });
                    });
                    if (stopEarly) return;
                }
                main.post(() -> {
                    if (improvementModel == engine) {
                        if (!review.remaining.isEmpty()) review.error = ui("review.retry_errors");
                        else if (review.translation) ModelImprovement.checkConsistency(snapshot, review,
                                ui("review.inconsistent_translation"));
                        finishImprovement(review, review.remaining.size() == queue.size()
                                ? ImprovementReview.Stage.FAILED : ImprovementReview.Stage.REVIEW);
                    }
                });
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                android.util.Log.w("AIPlayer", "Offline model review failed", error);
                main.post(() -> {
                    if (improvementModel != engine) return;
                    review.error = ui("review.interrupted_sentence", "number", Integer.toString(review.current + 1));
                    finishImprovement(review, ImprovementReview.Stage.FAILED);
                });
            }
        });
    }

    private void finishImprovement(ImprovementReview review, boolean stopped) {
        finishImprovement(review, stopped ? ImprovementReview.Stage.STOPPED : ImprovementReview.Stage.REVIEW);
    }

    private void finishImprovement(ImprovementReview review, ImprovementReview.Stage result) {
        if (review != activeImprovement || !review.running()) return;
        review.elapsed = android.os.SystemClock.elapsedRealtime() - review.started;
        review.stage = result;
        review.current = -1;
        if (improvementScan != null) improvementScan.cancel(true);
        improvementScan = null;
        clearImprovementTimeout();
        if (improvementEngine != null) improvementEngine.close();
        improvementEngine = null;
        if (improvementModel != null) {
            review.backendUsed = improvementModel.processorLabel();
            improvementModel.close();
        }
        improvementModel = null;
        work.endReviewService(review);
        saveImprovement(review);
        if (!destroyed && !isFinishing()) {
            if ((improvementDialogReview == review && improvementDialog.isShowing())
                    || (improvementList != null && improvementList.review == review
                            && improvementList.dialog.isShowing())) showImprovementDetails(review);
            refreshImprovement();
        }
    }

    private void stopImprovementForVideoTask() {
        if ((improvementEngine == null && improvementModel == null) || !session.busy) return;
        activeImprovement.error = ui("review.stopped_for_task");
        finishImprovement(activeImprovement, true);
    }

    private void clearImprovementTimeout() {
        if (improvementTimeout != null) main.removeCallbacks(improvementTimeout);
        improvementTimeout = null;
    }

    private void watchImprovement(ImprovementReview review, Runnable timeout) {
        clearImprovementTimeout();
        improvementTimeout = () -> {
            if (activeImprovement == review && review.running()) timeout.run();
        };
        main.postDelayed(improvementTimeout, improvementModel == null ? 120_000 : 180_000);
    }

    private String improvementSummary(ImprovementReview review) {
        switch (review.stage) {
            case QUEUED: return ui("review.queued", "count", Integer.toString(review.total));
            case SCAN: return ui("review.scanning", "progress", review.checked + "/" + review.total);
            case PREPARE: return ui("review.preparing", "name", improvementModelLabel(review));
            case GENERATE: return ui("task.suggesting", "progress", review.completed + "/" + review.batchSize);
            case STOPPED: return ui("task.stopped") + " · " + improvementCounts(review);
            case FAILED: return ui("review.failed") + " · " + improvementCounts(review);
            default: return ui("review.finished", "count", Long.toString(
                    review.entries.values().stream().filter(entry -> !entry.issue.isEmpty()).count()));
        }
    }

    private String improvementModelLabel(ImprovementReview review) {
        return review.modelLabel.isEmpty() ? "M2M100 INT8" : review.modelLabel;
    }

    private String improvementCounts(ImprovementReview review) {
        long proposals = review.entries.values().stream().filter(ImprovementReview.Entry::hasProposal).count();
        long flagged = review.entries.values().stream().filter(entry -> !entry.issue.isEmpty()).count();
        long failures = review.entries.values().stream().filter(entry -> !entry.error.isEmpty()).count();
        return ui("review.counts", "proposals", Long.toString(proposals))
                .replace("{flagged}", Long.toString(flagged)).replace("{failures}", Long.toString(failures));
    }

    private String reviewIssueLabel(String issue) {
        switch (issue) {
            case "Nghe lại đoạn có ký tự không nhận dạng được": return ui("review.issue_unknown_audio");
            case "Bản dịch đã được đánh dấu cần xem lại": return ui("review.issue_flagged");
            case "Có ký tự không nhận dạng được": return ui("review.issue_unknown_text");
            case "Kiểm tra đơn vị": return ui("review.issue_units");
            case "Có thể còn sót chữ nguồn": return ui("review.issue_source_left");
            default: return issue;
        }
    }

    private String improvementDuration(long ms) {
        return android.text.format.DateUtils.formatElapsedTime(Math.max(0, ms) / 1000);
    }

    private void updateImprovementStatus() {
        updateImprovementButtons();
        ImprovementReview review = activeImprovement;
        boolean visible = review != null && isCurrentImprovement(review);
        if (improvementStatus != null) {
            improvementStatus.setVisibility(visible ? View.VISIBLE : View.GONE);
            if (visible) improvementStatus.setText(improvementSummary(review));
        }
    }

    private void refreshImprovement() {
        main.removeCallbacks(improvementClock);
        if (destroyed) return;
        updateImprovementStatus();
        ImprovementReview review = activeImprovement;
        if (review != null && review.running()) {
            long now = android.os.SystemClock.elapsedRealtime();
            boolean queued = review.stage == ImprovementReview.Stage.QUEUED;
            boolean scanning = review.stage == ImprovementReview.Stage.SCAN;
            if ((queued || scanning) && now - review.stepStarted >= IMPROVEMENT_SCAN_TIMEOUT_MS) {
                String seconds = String.valueOf(IMPROVEMENT_SCAN_TIMEOUT_MS / 1000);
                if (queued || review.current < 0) {
                    review.error = ui(queued ? "review.queue_timeout" : "review.scan_prepare_timeout", "seconds", seconds);
                } else {
                    review.error = ui("review.scan_sentence_timeout", "seconds", seconds,
                            "number", String.valueOf(review.current + 1),
                            "time", TranscriptParser.formatTime(review.currentTime));
                }
                finishImprovement(review, ImprovementReview.Stage.FAILED);
                return;
            }
            if (improvementDialogReview == review && improvementDialog.isShowing()) {
                String current = review.current < 0 ? "" : "\n" + ui("review.sentence",
                        "number", String.valueOf(review.current + 1)) + " · " + TranscriptParser.formatTime(review.currentTime);
                String stepTime = improvementDuration(now - review.stepStarted);
                String step = "";
                if (scanning) {
                    step = "\n" + ui(review.current < 0 ? "review.prepare_rules" : "review.sentence_time")
                            + " · " + stepTime;
                } else if (!queued) {
                    step = "\n" + ui("review.current_step", "model", improvementModelLabel(review), "time", stepTime);
                }
                String eta = review.stage == ImprovementReview.Stage.GENERATE && review.timedSamples >= 3
                        ? "\n" + ui("review.eta", "time", improvementDuration(review.completedTime / review.timedSamples
                                * (review.batchSize - review.completed))) : "";
                improvementDialog.update(improvementSummary(review) + current + step
                        + "\n" + ui(queued ? "review.wait_elapsed" : "review.run_elapsed",
                                "time", improvementDuration(now - review.started)) + eta
                        + improvementBackendDetails(improvementModel == null
                                ? review.backendUsed : improvementModel.processorLabel())
                        + "\n" + improvementCounts(review) + "\n" + improvementSkippedLabel(review),
                        queued ? -1 : scanning ? TaskDetails.percent(review.checked, review.total)
                                : TaskDetails.percent(review.completed, review.batchSize),
                        improvementModelLabel(review) + improvementBackendDetails(review.backendUsed));
            }
            main.postDelayed(improvementClock, 1000);
        }
        updateHomeTask();
    }

    private void showImprovementDetails(ImprovementReview review) {
        if (improvementDialog != null) improvementDialog.dismiss();
        AlertDialog.Builder builder = new PlayerAppearance.DialogBuilder(this, settings)
                .setTitle(ui(review.titleKey())).setNegativeButton(review.running() ? ui("common.collapse") : ui("common.close"), null);
        if (review.running()) {
            improvementDialogReview = review;
            improvementDialog = new TaskPage(ui(review.titleKey()), review.name);
            improvementDialog.action(ui("common.collapse"), () -> {
                if (improvementList != null && improvementList.review == review) improvementList.dialog.dismiss();
                improvementDialog.dismiss();
            });
            improvementDialog.stop(ui(improvementModel != null ? "player.stream_pause" : "common.stop"),
                    () -> finishImprovement(review, true));
            improvementDialog.show();
            refreshImprovement();
            return;
        }
        improvementDialog = null;
        improvementDialogReview = null;
        boolean current = isCurrentImprovement(review) && hasVideo;
        long pending = review.remaining.size() + review.entries.values().stream().filter(entry -> entry.pending).count();
        String heading = improvementSummary(review) + "\n" + ui("review.checked_summary",
                "checked", String.valueOf(review.checked), "total", String.valueOf(review.total))
                + " · " + improvementSkippedLabel(review)
                + (review.batchSize == 0 ? "" : "\n" + ui("review.batch_summary",
                        "model", improvementModelLabel(review), "completed", String.valueOf(review.completed),
                        "total", String.valueOf(review.batchSize), "pending", String.valueOf(pending)))
                + improvementBackendDetails(review.backendUsed)
                + "\n" + ui("review.processing_time", "time", review.elapsed < 1000
                        ? ui("review.less_than_one_second") : improvementDuration(review.elapsed))
                + (review.error.isEmpty() ? "" : "\n" + review.error);
        if (!current) {
            showSheet(builder.setMessage(heading).setPositiveButton(ui("home.open"),
                    (dialog, which) -> openImprovementVideo(review)));
            return;
        }
        showImprovementList(review, heading);
    }

    private String improvementBackendDetails(String backend) {
        return backend.isEmpty() ? "" : "\n" + ui("task.backend_actual") + " · " + displayFailure(backend);
    }

    private String improvementSkippedLabel(ImprovementReview review) {
        return ui("review.skipped_manual", "skipped", String.valueOf(review.skipped),
                "manual", String.valueOf(review.manual));
    }

    private void openImprovementVideo(ImprovementReview review) {
        openImprovementVideo(review, false);
    }

    private void openImprovementVideo(ImprovementReview review, boolean retry) {
        Uri video = Uri.parse(review.video);
        if (!canResumeVideo(video) || session.busy || video.equals(work.transcriptMutation())) {
            showStatus(ui("review.video_unavailable"));
            return;
        }
        int request = ++openRequest;
        savePlaybackSession();
        sessionStore.load(video, restored -> {
            if (destroyed || request != openRequest || session.busy) return;
            if (restored == null || !review.identity.equals(java.util.Objects.toString(restored.identity, ""))) {
                showStatus(ui("review.transcript_unavailable"));
                return;
            }
            if (isCurrentImprovement(review) && video.equals(currentVideo)) showTaskVideo();
            else openVideo(video, restored);
            setTranscriptVisible(true);
            if (!isCurrentImprovement(review)) showStatus(ui("review.language_changed"));
            else if (retry && canStartImprovement(review.translation)) configureImprovement(review.translation);
            else showImprovementDetails(review);
        });
    }

    private void addImprovementText(LinearLayout item, String text, int icon, String description,
                                    PlayerAppearance.IconRole color, Runnable edit) {
        LinearLayout line = row(item);
        android.widget.ImageView marker = new android.widget.ImageView(this);
        marker.setImageResource(icon);
        marker.setImageTintList(android.content.res.ColorStateList.valueOf(color.color(this)));
        marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconLayout = new LinearLayout.LayoutParams(dp(18), dp(18));
        iconLayout.setMarginEnd(dp(PlayerAppearance.CONTROL_GAP_DP));
        line.addView(marker, iconLayout);
        TextView label = processingLabel(line, text);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        label.setContentDescription(description + ". " + text);
        label.setOnClickListener(view -> edit.run());
    }

    private void editImprovementEntry(ImprovementReview review, ImprovementReview.Entry entry) {
        if (!isCurrentImprovement(review) || session.busy) return;
        if (!entry.matches(session.cues)) {
            showStatus(ui("review.changed_sentence"));
            return;
        }
        if (review.translation) editCueTranslation(session.cues.get(entry.index), true,
                entry.hasProposal() ? entry.after : null);
        else editImprovementSource(review, entry);
    }

    private void editImprovementSource(ImprovementReview review, ImprovementReview.Entry entry) {
        TranscriptCue cue = session.cues.get(entry.index);
        LinearLayout content = form();
        processingLabel(content, ui("review.current_original") + "\n" + cue.sourceText);
        EditText original = new EditText(this);
        original.setHint(ui("review.edit_original"));
        original.setText(entry.hasProposal() ? entry.after : cue.sourceText);
        content.addView(original);
        AlertDialog dialog = sheet(ui("review.edit_original_at", "time", TranscriptParser.formatTime(cue.startMs)), content)
                .setNegativeButton(ui("common.close"), null).setNeutralButton(ui("common.hide_keyboard"), null).create();
        LinearLayout actions = row(content);
        button(actions, ui("player.replay"), () -> {
            if (isCurrentSentence(entry.index, cue)) playImprovementCue(dialog, cue);
        });
        Button split = button(actions, ui("transcript.split"), () -> {
            if (isCurrentSentence(entry.index, cue)) {
                chooseSentenceSplitPoint(entry.index, cue, dialog::dismiss);
            }
        });
        split.setEnabled(cue.endMs - cue.startMs >= 2 && cue.sourceText.length() >= 2);
        LinearLayout saveActions = row(content);
        LinearLayout.LayoutParams layout = (LinearLayout.LayoutParams) saveActions.getLayoutParams();
        layout.topMargin = dp(PlayerAppearance.CONTROL_GAP_DP);
        saveActions.setLayoutParams(layout);
        content.setPaddingRelative(content.getPaddingStart(), content.getPaddingTop(), content.getPaddingEnd(), 0);
        java.util.function.Consumer<Boolean> save = next -> {
            if (!isCurrentImprovement(review) || !isCurrentSentence(entry.index, cue)) return;
            String value = original.getText().toString().trim();
            if (value.isEmpty()) return;
            ImprovementReview.Entry nextEntry = null;
            if (next && improvementList != null && improvementList.review == review) {
                for (ImprovementReview.Entry candidate : improvementList.entries) {
                    if (candidate.index > entry.index) {
                        nextEntry = candidate;
                        break;
                    }
                }
            }
            if (!value.equals(cue.sourceText)) {
                TranscriptCue corrected = cue.copy();
                corrected.sourceText = value;
                corrected.wordStarts = null;
                corrected.syncTranslationAfterSourceEdit();
                List<TranscriptCue> edited = new ArrayList<>(session.cues);
                edited.set(entry.index, corrected);
                session.replaceSentences(edited);
            }
            dialog.dismiss();
            if (nextEntry != null) editImprovementEntry(review, nextEntry);
        };
        stylePrimaryButton(button(saveActions, ui("review.save_original"), () -> save.accept(false)));
        if (improvementList != null && improvementList.review == review
                && improvementList.entries.stream().anyMatch(row -> row.index > entry.index)) {
            button(saveActions, ui("review.save_next"), () -> save.accept(true));
        }
        showSentenceEditor(dialog);
    }

    private void playImprovementCue(AlertDialog dialog, TranscriptCue cue) {
        if (!hasVideo || player.getCurrentMediaItem() == null) return;
        if (improvementAudioStop != null) improvementAudioStop.cancel();
        read = CueTimeline.Mode.OFF;
        speech.stop();
        updateControls(null);
        waitingForCaptionBuffer = false;
        player.seekTo(cue.startMs);
        if (cue.endMs > cue.startMs) {
            improvementAudioStop = player.createMessage((type, payload) -> {
                improvementAudioStop = null;
                player.pause();
            }).setPosition(cue.endMs).send();
        }
        dialog.setOnDismissListener(window -> {
            if (improvementAudioStop == null) return;
            improvementAudioStop.cancel();
            improvementAudioStop = null;
            player.pause();
        });
        player.play();
    }

    private androidx.media3.exoplayer.PlayerMessage improvementAudioStop;

    private ImprovementList improvementList;

    private void showImprovementList(ImprovementReview review, String heading) {
        if (improvementList != null && improvementList.review == review) {
            improvementList.heading.setText(heading);
            if (!improvementList.dialog.isShowing()) showSheet(improvementList.dialog);
            improvementList.refresh();
            return;
        }
        if (improvementList != null) improvementList.dialog.dismiss();
        ImprovementList screen = new ImprovementList(review, heading);
        improvementList = screen;
        showSheet(screen.dialog);
        screen.refresh();
    }

    private enum ImprovementFilter { ISSUES, PROPOSALS, ERRORS, ALL }

    private final class ImprovementList {
        final ImprovementReview review;
        final AlertDialog dialog;
        final TextView heading;
        final Spinner filters;
        final ListView list = new ListView(MainActivity.this);
        final List<ImprovementReview.Entry> entries = new ArrayList<>();
        final java.util.Map<Integer, ImprovementReview.Entry> selected = new java.util.LinkedHashMap<>();
        final List<ImprovementFilter> options = new ArrayList<>();
        final Button generate;
        final Button modelReview;
        final Button apply;
        final Button undo;
        final Button retry;
        final android.widget.BaseAdapter adapter;
        ImprovementFilter filter = ImprovementFilter.ISSUES;
        long version = -1;

        ImprovementList(ImprovementReview review, String summary) {
            this.review = review;
            LinearLayout content = form();
            LinearLayout header = row(content);
            heading = processingLabel(header, summary);
            heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            if (!review.remaining.isEmpty()) {
                boolean retry = review.stage == ImprovementReview.Stage.REVIEW;
                iconButton(header, retry ? R.drawable.ic_control_refresh : R.drawable.ic_home_play, ui(retry
                        ? "review.retry_errors" : "common.continue"), false, () -> {
                    ContextModelStore model = work.models.contextModel(review.modelLabel);
                    if (checkImprovementModel(model, () -> showImprovementDetails(review))) {
                        runImprovementModel(review, model, new ArrayList<>(review.remaining));
                    }
                });
            }
            Button more = iconButton(header, R.drawable.ic_control_more, ui("review.options"), false, null);
            more.setOnClickListener(view -> showOptions(more));
            filters = selection(content, ui("review.display"), Collections.singletonList(ui("review.all")), 0);
            int height = Math.min(320, getResources().getConfiguration().screenHeightDp / 2);
            content.addView(list, new LinearLayout.LayoutParams(-1, dp(height)));
            TextView empty = processingLabel(content, ui("review.empty_filter"));
            list.setEmptyView(empty);
            modelReview = button(row(content), ui("transcript.review_model"), () -> {
                List<Integer> indices = selected.values().stream().filter(this::canReviewWithModel)
                        .map(entry -> entry.index).collect(java.util.stream.Collectors.toList());
                if (!indices.isEmpty()) chooseImprovementModel(review, indices);
            });
            LinearLayout actions = row(content);
            generate = button(actions, ui("review.generate"), () -> {
                List<Integer> indices = selected.values().stream().filter(this::canGenerate)
                        .map(entry -> entry.index).collect(java.util.stream.Collectors.toList());
                if (!indices.isEmpty()) chooseImprovementSource(review, indices);
            });
            apply = button(actions, ui("common.apply"), this::applySelected);
            undo = button(actions, ui("transcript.undo"), () -> {
                if (isCurrentImprovement(review) && session.canUndoImprovements(review.translation)) {
                    session.undoImprovements();
                    refresh();
                }
            });
            retry = button(actions, ui("review.retry_errors"), () -> startImprovementBatch(
                    review, review.modelSource, improvementIndices(review, true)));
            dialog = new PlayerAppearance.DialogBuilder(MainActivity.this, settings)
                    .setTitle(ui(review.titleKey())).setView(content).setNegativeButton(ui("common.close"), null).create();
            adapter = new android.widget.BaseAdapter() {
                @Override public int getCount() { return entries.size(); }
                @Override public ImprovementReview.Entry getItem(int position) { return entries.get(position); }
                @Override public long getItemId(int position) { return getItem(position).index; }

                @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
                    ImprovementReview.Entry entry = getItem(position);
                    LinearLayout item = column();
                    item.setPadding(0, 0, 0, dp(8));
                    Runnable edit = () -> editImprovementEntry(review, entry);
                    LinearLayout header = row(item);
                    header.setGravity(Gravity.CENTER_VERTICAL);
                    TextView time = processingLabel(header, ui("review.sentence", "number", Integer.toString(entry.index + 1))
                            + " · " + TranscriptParser.formatTime(entry.time));
                    time.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                    time.setMinHeight(dp(48));
                    time.setGravity(Gravity.CENTER_VERTICAL);
                    time.setOnClickListener(view -> edit.run());
                    List<String> issues = new ArrayList<>(Arrays.asList(entry.issue.split(" · ")));
                    if (issues.remove(TranscriptImprovements.NUMBER_ISSUE)) {
                        iconButton(header, R.drawable.ic_review_numbers, ui("transcript.check_numbers"), false,
                                () -> showSheet(new PlayerAppearance.DialogBuilder(MainActivity.this, settings)
                                        .setTitle(ui("transcript.check_numbers"))
                                        .setMessage(ui("review.numbers_help"))
                                        .setPositiveButton(ui("common.close"), null)));
                    }
                    if (!review.translation && issues.remove(TranscriptImprovements.REPEATED_WORD_ISSUE)) {
                        iconButton(header, R.drawable.ic_review_hearing,
                                ui("review.listen_repeat"), false, edit);
                    }
                    if (canGenerate(entry) || canApply(entry) || canReviewWithModel(entry)) {
                        android.widget.CheckBox check = new android.widget.CheckBox(MainActivity.this);
                        check.setButtonTintList(PlayerAppearance.controlIconTint(MainActivity.this));
                        check.setContentDescription(ui("transcript.select_sentence", "number", Integer.toString(entry.index + 1)));
                        check.setChecked(selected.containsKey(entry.index));
                        check.setOnCheckedChangeListener((view, checked) -> {
                            if (checked) selected.put(entry.index, entry);
                            else selected.remove(entry.index);
                            updateActions();
                        });
                        header.addView(check, new LinearLayout.LayoutParams(dp(48), dp(48)));
                    }
                    addImprovementText(item, review.translation ? entry.source : entry.before,
                            R.drawable.ic_control_transcript, ui("review.current_original"), PlayerAppearance.IconRole.VIDEO, edit);
                    if (review.translation) {
                        addImprovementText(item, entry.before.isEmpty() ? ui("transcript.translation_missing") : entry.before,
                                R.drawable.ic_control_translate, ui("review.current_translation"),
                                PlayerAppearance.IconRole.TRANSCRIPT, edit);
                    }
                    if (entry.hasProposal()) {
                        if (review.translation) {
                            processingLabel(item, ui("review.suggestion_text", "text", entry.after))
                                    .setOnClickListener(view -> edit.run());
                        } else {
                            addImprovementText(item, entry.after, R.drawable.ic_review_proposal, ui("review.suggestion"),
                                    PlayerAppearance.IconRole.TRANSCRIPT, edit);
                        }
                    }
                    String remainingIssues = issues.stream().map(MainActivity.this::reviewIssueLabel)
                            .collect(java.util.stream.Collectors.joining(" · "));
                    if (!remainingIssues.isEmpty()) processingLabel(item, remainingIssues)
                            .setOnClickListener(view -> edit.run());
                    if (!entry.error.isEmpty()) processingLabel(item, entry.error)
                            .setOnClickListener(view -> edit.run());
                    return item;
                }
            };
            list.setAdapter(adapter);
            filters.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view,
                                                     int position, long id) {
                    if (position >= options.size() || filter == options.get(position)) return;
                    filter = options.get(position);
                    selected.clear();
                    rebuildRows();
                    list.setSelection(0);
                }
                @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            });
        }

        private boolean canGenerate(ImprovementReview.Entry entry) {
            return review.remaining.isEmpty() && review.translation && !review.running() && !session.busy && entry.matches(session.cues)
                    && session.cues.get(entry.index).translationOrigin == TranscriptCue.TranslationOrigin.AUTOMATIC;
        }

        private boolean canReviewWithModel(ImprovementReview.Entry entry) {
            if (!review.remaining.isEmpty() || review.running() || session.busy || !entry.matches(session.cues)) return false;
            TranscriptCue cue = session.cues.get(entry.index);
            return TranscriptImprovements.eligible(cue, review.translation);
        }

        private boolean canApply(ImprovementReview.Entry entry) {
            return !review.running() && !session.busy && !review.remaining.contains(entry.index)
                    && entry.hasProposal() && entry.matches(session.cues)
                    && !(entry.issue.contains(TranscriptImprovements.NUMBER_ISSUE)
                        && TranscriptImprovements.changesNumbersOrUnits(entry.before, entry.after));
        }

        private void updateActions() {
            modelReview.setVisibility(improvementModelUnavailable() == null
                    && selected.values().stream().anyMatch(this::canReviewWithModel)
                    ? View.VISIBLE : View.GONE);
            long generation = selected.values().stream().filter(this::canGenerate).count();
            long application = selected.values().stream().filter(this::canApply).count();
            generate.setText(getString(R.string.text_count, ui("review.generate"), generation));
            generate.setVisibility(generation > 0 ? View.VISIBLE : View.GONE);
            apply.setText(getString(R.string.text_count, ui("common.apply"), application));
            apply.setVisibility(application > 0 ? View.VISIBLE : View.GONE);
            undo.setVisibility(session.canUndoImprovements(review.translation) ? View.VISIBLE : View.GONE);
            retry.setVisibility(review.remaining.isEmpty() && filter == ImprovementFilter.ERRORS
                    && !improvementIndices(review, true).isEmpty() ? View.VISIBLE : View.GONE);
        }

        void refresh() {
            if (!isCurrentImprovement(review)) {
                dialog.dismiss();
                return;
            }
            version = session.transcriptVersion();
            selected.values().removeIf(entry -> !entry.matches(session.cues)
                    || (review.entries.containsKey(entry.index) && review.entries.get(entry.index) != entry));
            options.clear();
            options.add(ImprovementFilter.ISSUES);
            options.add(ImprovementFilter.PROPOSALS);
            if (!improvementIndices(review, true).isEmpty()) options.add(ImprovementFilter.ERRORS);
            options.add(ImprovementFilter.ALL);
            if (!options.contains(filter)) filter = ImprovementFilter.ISSUES;
            List<String> labels = new ArrayList<>();
            for (ImprovementFilter option : options) {
                switch (option) {
                    case ISSUES: labels.add(review.translation ? ui("review.needs_review") : ui("review.needs_listening")); break;
                    case PROPOSALS: labels.add(ui("review.has_suggestion")); break;
                    case ERRORS: labels.add(ui("review.errors")); break;
                    default: labels.add(ui("review.all"));
                }
            }
            android.widget.ArrayAdapter<String> choices = new android.widget.ArrayAdapter<>(MainActivity.this,
                    android.R.layout.simple_spinner_item, labels);
            choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            filters.setAdapter(choices);
            filters.setSelection(options.indexOf(filter));
            rebuildRows();
        }

        private void rebuildRows() {
            int first = list.getFirstVisiblePosition();
            View child = list.getChildAt(0);
            int offset = child == null ? 0 : child.getTop();
            entries.clear();
            for (int i = 0; i < session.cues.size(); i++) {
                ImprovementReview.Entry entry = review.entries.get(i);
                boolean valid = entry != null && entry.matches(session.cues);
                if (filter == ImprovementFilter.ALL) {
                    entries.add(valid ? entry : new ImprovementReview.Entry(i, session.cues.get(i),
                            review.translation, null));
                } else if (valid && (filter == ImprovementFilter.ISSUES && !entry.issue.isEmpty()
                        || filter == ImprovementFilter.PROPOSALS && entry.hasProposal()
                        || filter == ImprovementFilter.ERRORS && !entry.error.isEmpty())) {
                    entries.add(entry);
                }
            }
            adapter.notifyDataSetChanged();
            if (!entries.isEmpty()) list.setSelectionFromTop(Math.min(first, entries.size() - 1), offset);
            updateActions();
        }

        private void applySelected() {
            if (!isCurrentImprovement(review) || session.busy) return;
            List<TranscriptImprovements.Suggestion> changes = new ArrayList<>();
            for (ImprovementReview.Entry entry : selected.values()) {
                if (canApply(entry)) changes.add(entry.suggestion());
            }
            if (changes.isEmpty()) return;
            selected.clear();
            for (TranscriptImprovements.Suggestion change : changes) review.entries.remove(change.index);
            session.applyImprovements(session.transcriptVersion(), review.translation, changes);
            saveImprovement(review);
            updateImprovementStatus();
            showImprovementDetails(review);
        }

        private void showOptions(View anchor) {
            PlayerPopupMenu menu = new PlayerPopupMenu(anchor, settings);
            if (!review.translation && entries.stream().anyMatch(entry ->
                    canApply(entry) && !entry.contentChanged && entry.issue.isEmpty())) {
                menu.add(ui("transcript.select_format_suggestions")).setOnMenuItemClickListener(item -> {
                    for (ImprovementReview.Entry entry : entries) {
                        if (canApply(entry) && !entry.contentChanged && entry.issue.isEmpty()) {
                            selected.put(entry.index, entry);
                        }
                    }
                    adapter.notifyDataSetChanged();
                    updateActions();
                    return true;
                });
            }
            menu.add(review.stage == ImprovementReview.Stage.FAILED ? ui("transcript.retry_review") : ui("transcript.review_again"))
                    .setOnMenuItemClickListener(item -> {
                if (canStartImprovement(review.translation)) {
                    dialog.dismiss();
                    configureImprovement(review.translation);
                }
                return true;
            });
            List<Integer> pending = improvementIndices(review, false);
            if (!pending.isEmpty()) {
                menu.add(ui("transcript.resume_pending_sentences")).setOnMenuItemClickListener(item -> {
                    startImprovementBatch(review, review.modelSource, pending);
                    return true;
                });
            }
            menu.show();
        }
    }

    private void chooseImprovementSource(ImprovementReview review, List<Integer> indices) {
        if (!isCurrentImprovement(review) || session.busy) return;
        long version = session.transcriptVersion();
        List<String> sources = new ArrayList<>(SOURCE_LANGUAGES);
        sources.remove(review.language);
        String preferred = review.modelSource.isEmpty() ? session.sourceLanguage : review.modelSource;
        LinearLayout content = form();
        Spinner source = languages(content, ui("transcript.source_language"), sources, preferred);
        processingLabel(content, "M2M100 INT8 · " + ui("review.selected", "count", Integer.toString(indices.size())));
        showSheet(sheet(ui("transcript.make_suggestion"), content).setNegativeButton(ui("common.cancel"), null)
                .setPositiveButton(ui("common.start"), (window, button) -> {
                    if (version != session.transcriptVersion()) {
                        showStatus(ui("review.reselect_sentences"));
                        return;
                    }
                    startImprovementBatch(review, sources.get(source.getSelectedItemPosition()), indices);
                }));
    }

    private List<Integer> improvementIndices(ImprovementReview review, boolean failures) {
        List<Integer> indices = new ArrayList<>();
        for (ImprovementReview.Entry entry : review.entries.values()) {
            if ((failures ? !entry.error.isEmpty() : entry.pending) && entry.matches(session.cues)) {
                indices.add(entry.index);
            }
        }
        return indices;
    }

    private void startImprovementBatch(ImprovementReview review, String source, List<Integer> indices) {
        if (!isCurrentImprovement(review) || session.busy
                || (activeImprovement != null && activeImprovement.running())) return;
        if (!SOURCE_LANGUAGES.contains(source) || review.language.isEmpty() || source.equals(review.language)) {
            showStatus(ui("review.different_languages"));
            return;
        }
        if (!ContextModelStore.supported() || !work.models.m2m.installed() || work.models.m2mInstall(work.models.m2m).active) {
            showSheet(new PlayerAppearance.DialogBuilder(this, settings).setTitle("M2M100 INT8")
                    .setMessage(ui("review.m2m_requirements"))
                    .setPositiveButton(ui("common.back"), (dialog, which) -> showImprovementDetails(review)));
            return;
        }
        List<ImprovementReview.Entry> queue = new ArrayList<>();
        for (int index : indices) {
            if (index < 0 || index >= session.cues.size()) continue;
            TranscriptCue cue = session.cues.get(index);
            if (cue.translationOrigin != TranscriptCue.TranslationOrigin.AUTOMATIC) continue;
            ImprovementReview.Entry entry = review.entries.get(index);
            if (entry == null || !entry.matches(session.cues)) {
                entry = new ImprovementReview.Entry(index, cue, true, null);
                review.entries.put(index, entry);
            }
            entry.pending = true;
            entry.error = "";
            queue.add(entry);
        }
        if (queue.isEmpty()) {
            showStatus(ui("review.no_eligible_sentence"));
            showImprovementDetails(review);
            return;
        }
        activeImprovement = review;
        review.modelSource = source;
        review.modelLabel = "";
        review.backendUsed = "";
        if (improvementList != null && improvementList.review == review) {
            improvementList.selected.clear();
        }
        review.error = "";
        review.stage = ImprovementReview.Stage.PREPARE;
        review.started = review.stepStarted = android.os.SystemClock.elapsedRealtime();
        review.batchSize = queue.size();
        review.completed = review.timedSamples = 0;
        review.completedTime = 0;
        saveImprovement(review);
        M2mTranslation engine = new M2mTranslation(work.models.m2m);
        improvementEngine = engine;
        String glossary = session.translationGlossary() + "\n" + review.rules;
        watchImprovement(review, () -> {
            review.error = ui("review.open_timeout");
            finishImprovement(review, true);
        });
        engine.prepare().addOnCompleteListener(task -> {
            if (improvementEngine != engine) return;
            clearImprovementTimeout();
            if (!task.isSuccessful()) {
                review.error = ui("models.m2m_open_failed");
                finishImprovement(review, true);
                return;
            }
            review.stage = ImprovementReview.Stage.GENERATE;
            generateImprovement(review, engine, queue, glossary);
        });
        showImprovementDetails(review);
    }

    private void generateImprovement(ImprovementReview review, M2mTranslation engine,
                                     List<ImprovementReview.Entry> queue, String glossary) {
        if (review.completed >= queue.size()) {
            finishImprovement(review, false);
            return;
        }
        ImprovementReview.Entry entry = queue.get(review.completed);
        review.current = entry.index;
        review.currentTime = entry.time;
        review.stepStarted = android.os.SystemClock.elapsedRealtime();
        watchImprovement(review, () -> {
            entry.error = ui("review.suggestion_timeout");
            entry.pending = false;
            review.completed++;
            review.error = ui("review.saved_continue");
            finishImprovement(review, true);
        });
        engine.translate(review.modelSource, review.language, entry.source).addOnCompleteListener(task -> {
            if (improvementEngine != engine) return;
            clearImprovementTimeout();
            String result = task.isSuccessful() ? task.getResult() : null;
            if (result == null || result.trim().isEmpty()) {
                entry.error = ui("review.no_m2m_suggestion");
            } else {
                entry.after = TranscriptImprovements.improveText(result, review.language, review.rules);
                entry.contentChanged = true;
                entry.generatedTranslation = true;
                TranscriptCue candidate = new TranscriptCue(entry.time, entry.time, entry.source);
                candidate.setTranslation(entry.after, TranscriptCue.TranslationOrigin.AUTOMATIC);
                entry.issue = TranscriptImprovements.translationIssue(candidate, review.language, glossary);
                review.completedTime += android.os.SystemClock.elapsedRealtime() - review.stepStarted;
                review.timedSamples++;
            }
            entry.pending = false;
            review.completed++;
            saveImprovement(review);
            generateImprovement(review, engine, queue, glossary);
        });
    }

    private void refreshTranscript() {
        if (improvementList != null && improvementList.dialog.isShowing()
                && improvementList.version != session.transcriptVersion()) improvementList.refresh();
        updateImprovementStatus();
        String remaining = displayFailure(session.translationWorkSummary());
        boolean interrupted = session.failedTask() == VideoSession.Task.TRANSLATION;
        boolean hasWork = !session.busy && (interrupted || !remaining.isEmpty());
        transcriptMissing.setText(ui("transcript.continue_translation"));
        transcriptMissing.setVisibility(hasWork ? View.VISIBLE : View.GONE);
        transcriptMissing.setEnabled(hasWork);
        String interruption = displayFailure(session.translationInterruption);
        String summary = !hasWork ? "" : interrupted
                ? (remaining.isEmpty() ? interruption : interruption + " · " + remaining) : remaining;
        if (!summary.contentEquals(transcriptTranslationStatus.getText())) {
            transcriptTranslationStatus.setText(summary);
        }
        transcriptTranslationStatus.setVisibility(summary.isEmpty() ? View.GONE : View.VISIBLE);
        missingTranslationNotice.setText(summary);
        updateTranscriptToolbarVisibility();
        cueAdapter.notifyDataSetChanged();
        markVisibleResult();
    }

    private boolean editSentenceRow(int index) {
        if (session.busy) return false;
        TranscriptCue sentence = session.cues.get(index);
        boolean hasNext = index + 1 < session.cues.size();
        String[] actions = hasNext ? new String[]{ui("transcript.edit_source_sentence"), ui("transcript.split"), ui("transcript.merge_next")}
                : new String[]{ui("transcript.edit_source_sentence"), ui("transcript.split")};
        new PlayerAppearance.DialogBuilder(this, settings).setTitle(ui("transcript.edit_sentence"))
                .setItems(actions, (dialog, action) -> {
                    if (!isCurrentSentence(index, sentence)) return;
                    if (action == 2) {
                        List<TranscriptCue> edited = new ArrayList<>(session.cues);
                        TranscriptCue next = edited.remove(index + 1);
                        edited.set(index, TranscriptSentences.cue(sentence.startMs, next.endMs,
                                sentence.sourceText + " " + next.sourceText));
                        session.replaceSentences(edited);
                        return;
                    }
                    if (action == 1) {
                        chooseSentenceSplitPoint(index, sentence, () -> {});
                        return;
                    }
                    LinearLayout fields = form();
                    EditText text = new EditText(this);
                    text.setText(sentence.sourceText);
                    fields.addView(text);
                    Button listen = button(row(fields), ui("player.replay"), () -> {});
                    AlertDialog editor = sheet(ui("transcript.edit_source_sentence"), fields)
                            .setNegativeButton(ui("common.cancel"), null)
                            .setNeutralButton(ui("common.hide_keyboard"), null)
                            .setPositiveButton(ui("common.save"), (window, which) -> {
                                if (!isCurrentSentence(index, sentence)) return;
                                String value = text.getText().toString().trim();
                                if (value.isEmpty() || value.equals(sentence.sourceText)) return;
                                TranscriptCue corrected = sentence.copy();
                                corrected.sourceText = value;
                                corrected.wordStarts = null;
                                corrected.syncTranslationAfterSourceEdit();
                                List<TranscriptCue> edited = new ArrayList<>(session.cues);
                                edited.set(index, corrected);
                                session.replaceSentences(edited);
                            }).create();
                    listen.setOnClickListener(view -> {
                        if (isCurrentSentence(index, sentence)) playImprovementCue(editor, sentence);
                    });
                    showSentenceEditor(editor);
                }).setNegativeButton(ui("common.close"), null).show();
        return true;
    }

    private void chooseSentenceSplitPoint(int index, TranscriptCue sentence, Runnable onContinue) {
        String source = sentence.sourceText;
        LinearLayout fields = form();
        EditText text = new EditText(this);
        text.setText(source);
        text.setContentDescription(ui("transcript.split_source"));
        text.setShowSoftInputOnFocus(false);
        text.setFilters(new android.text.InputFilter[]{(input, start, end, current, from, to) ->
                current.subSequence(from, to)});
        fields.addView(text);
        AlertDialog picker = sheet(ui("transcript.split_cursor"), fields)
                .setNegativeButton(ui("common.cancel"), null).setPositiveButton(ui("common.continue"), null).create();
        showSheet(picker);
        picker.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!isCurrentSentence(index, sentence)) {
                picker.dismiss();
                return;
            }
            int cut = text.getSelectionStart();
            if (cut <= 0 || cut >= source.length() || text.getSelectionEnd() != cut
                    || sentence.endMs - sentence.startMs < 2
                    || (Character.isHighSurrogate(source.charAt(cut - 1))
                        && Character.isLowSurrogate(source.charAt(cut)))) {
                text.setError(ui("transcript.split_invalid_point"));
                return;
            }
            String first = source.substring(0, cut).trim();
            String second = source.substring(cut).trim();
            if (first.isEmpty() || second.isEmpty()) {
                text.setError(ui("transcript.split_empty_part"));
                return;
            }
            picker.dismiss();
            onContinue.run();
            long split = sentence.startMs + Math.round((sentence.endMs - sentence.startMs)
                    * (double) cut / source.length());
            showSentenceSplitTiming(index, sentence, first, second, split);
        });
    }

    private void showSentenceSplitTiming(int index, TranscriptCue sentence, String first, String second,
                                         long suggestedTime) {
        MediaItem item = player.getCurrentMediaItem();
        if (item == null) return;
        long duration = sentence.endMs - sentence.startMs;
        long[] split = {Math.max(sentence.startMs + 1, Math.min(sentence.endMs - 1, suggestedTime))};
        LinearLayout form = form();
        processingLabel(form, first + "\n\n" + second);
        TextView timing = processingLabel(form, "");
        SeekBar position = new SeekBar(this);
        position.setContentDescription(ui("transcript.split_time"));
        int steps = (int) Math.min(1000, duration - 2);
        position.setMax(steps);
        position.setProgress(steps == 0 ? 0 : (int) Math.round(
                (split[0] - sentence.startMs - 1) * (double) steps / (duration - 2)));
        form.addView(position);
        Runnable refresh = () -> {
            long time = split[0];
            String timestamp = String.format(Locale.ROOT, "%s.%03d", TranscriptParser.formatTime(time), time % 1000);
            timing.setText(ui("transcript.split_timestamp", "time", timestamp));
        };
        refresh.run();

        ExoPlayer[] preview = {null};
        Runnable stopPreview = () -> {
            if (preview[0] != null) {
                preview[0].release();
                preview[0] = null;
            }
        };
        position.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser || steps == 0) return;
                split[0] = sentence.startMs + 1 + Math.round((duration - 2) * (double) value / steps);
                stopPreview.run();
                refresh.run();
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        AlertDialog dialog = sheet(ui("transcript.adjust_split_time"), form)
                .setNegativeButton(ui("common.cancel"), null)
                .setNeutralButton(ui("settings.preview"), null)
                .setPositiveButton(ui("common.save"), (window, which) -> {
                    if (!isCurrentSentence(index, sentence)) return;
                    List<TranscriptCue> edited = new ArrayList<>(session.cues);
                    edited.set(index, TranscriptSentences.cue(sentence.startMs, split[0], first));
                    edited.add(index + 1, TranscriptSentences.cue(split[0], sentence.endMs, second));
                    session.replaceSentences(edited);
                }).create();
        sentenceSplitDialog = dialog;
        dialog.setOnDismissListener(window -> {
            stopPreview.run();
            if (sentenceSplitDialog == dialog) sentenceSplitDialog = null;
        });
        showSheet(dialog);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
            stopPreview.run();
            pausePlayback();
            speech.stop();
            long start = Math.max(sentence.startMs, split[0] - 1500);
            long end = Math.min(sentence.endMs, split[0] + 1500);
            ExoPlayer audio = new ExoPlayer.Builder(this).build();
            preview[0] = audio;
            audio.setTrackSelectionParameters(audio.getTrackSelectionParameters().buildUpon()
                    .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_VIDEO, true).build());
            audio.addListener(new Player.Listener() {
                @Override public void onPlayerError(@NonNull PlaybackException error) {
                    if (preview[0] == audio) {
                        timing.setText(ui("transcript.preview_failed"));
                        stopPreview.run();
                    }
                }
            });
            audio.setMediaItem(item.buildUpon().setClippingConfiguration(
                    new MediaItem.ClippingConfiguration.Builder().setStartPositionMs(start)
                            .setEndPositionMs(end).build()).build());
            audio.prepare();
            audio.play();
        });
    }


    private boolean isCurrentSentence(int index, TranscriptCue sentence) {
        return !session.busy && index < session.cues.size() && session.cues.get(index) == sentence;
    }

    private boolean editTranscriptRow(int position) {
        if (session.busy) return false;
        TranscriptCue cue = session.cues.get(position);
        boolean editable = session.canEditTranslation(cue);
        if (!editable) return editSentenceRow(position);
        showSheet(new PlayerAppearance.DialogBuilder(this, settings)
                .setItems(new String[]{ui("review.edit_original"), ui("transcript.edit_translation")}, (dialog, index) -> {
                    if (!isCurrentSentence(position, cue)) return;
                    if (index == 0) editSentenceRow(position);
                    else editCueTranslation(cue);
                }));
        return true;
    }

    private void markVisibleResult() {
        if (!started || session.busy || !transcriptPanel.isShown() || session.cues.isEmpty()) return;
        boolean completeTranslation = session.targetLanguage != null && session.missingTranslations() == 0;
        for (VideoWork.Result result : work.unreadResults()) {
            if (result.video.equals(currentVideo) && (result.task == VideoSession.Task.TRANSCRIPT
                    || (result.task == VideoSession.Task.TRANSLATION && completeTranslation))) {
                work.markResultViewed(result);
            }
        }
    }

    private final class TranscriptRow extends LinearLayout {
        private final LinearLayout content;
        private final TextView timestamp;
        private final TextView source;
        private final TextView translation;
        private final LinearLayout translationLine;
        private final ImageView translationIcon;
        private final Button more;

        TranscriptRow() {
            super(MainActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            content = new LinearLayout(MainActivity.this);
            content.setOrientation(VERTICAL);
            content.setPadding(0, dp(8), 0, dp(8));
            addView(content, new LinearLayout.LayoutParams(0, -2, 1));

            timestamp = new TextView(MainActivity.this);
            timestamp.setTextColor(PlayerAppearance.color(MainActivity.this, android.R.attr.textColorSecondary));
            content.addView(timestamp);
            source = new TextView(MainActivity.this);
            ImageView sourceIcon = new ImageView(MainActivity.this);
            sourceIcon.setImageResource(R.drawable.ic_control_transcript);
            int sourceColor = PlayerAppearance.IconRole.VIDEO.color(MainActivity.this);
            sourceIcon.setColorFilter(sourceColor);
            source.setTextColor(sourceColor);
            addLine(source, sourceIcon);
            translation = new TextView(MainActivity.this);
            translationIcon = new ImageView(MainActivity.this);
            translationLine = addLine(translation, translationIcon);

            more = compactButton(this, "⋮", null);
            PlayerAppearance.styleButton(more, PlayerAppearance.ButtonRole.UTILITY, settings);
            more.setLayoutParams(new LinearLayout.LayoutParams(dp(48), -2));
        }

        private LinearLayout addLine(TextView text, ImageView icon) {
            LinearLayout line = new LinearLayout(MainActivity.this);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout icons = new FrameLayout(MainActivity.this);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(26), dp(16));
            iconParams.setMarginEnd(dp(6));
            line.addView(icons, iconParams);
            icons.addView(icon,
                    new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP | Gravity.START));
            text.setIncludeFontPadding(false);
            line.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            content.addView(line, new LinearLayout.LayoutParams(-1, -2));
            return line;
        }

        void bind(TranscriptCue cue, String time, boolean active, boolean pendingReview) {
            timestamp.setText(time);
            source.setText(cue.sourceText);
            source.setContentDescription(ui("transcript.source_a11y", "text", cue.sourceText));
            boolean translated = cue.hasTranslation();
            translationLine.setVisibility(translated ? VISIBLE : GONE);
            translation.setText(translated ? cue.targetText : null);
            translation.setContentDescription(translated ? ui(pendingReview
                    ? "transcript.review_a11y" : "transcript.translation_a11y", "text", cue.targetText) : null);
            translationIcon.setImageResource(pendingReview
                    ? R.drawable.ic_transcript_pending : R.drawable.ic_control_translate);
            int translationColor = (pendingReview ? PlayerAppearance.IconRole.WARNING
                    : PlayerAppearance.IconRole.TRANSCRIPT).color(MainActivity.this);
            translationIcon.setColorFilter(translationColor);
            translation.setTextColor(translationColor);
            for (TextView text : new TextView[]{timestamp, source, translation}) {
                text.setTextSize(settings.textSize(12));
                text.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            }
        }
    }

    private final class CueAdapter extends BaseAdapter {
        long startTime(int position) {
            return session.cues.get(position).startMs;
        }

        @Override public int getCount() { return session.cues.size(); }
        @Override public TranscriptCue getItem(int position) { return session.cues.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View recycled, ViewGroup parent) {
            TranscriptRow row = recycled == null ? new TranscriptRow() : (TranscriptRow) recycled;
            Button more = row.more;
            boolean active = position == activeRow;
            TranscriptCue cue = getItem(position);
            String timestamp = TranscriptParser.formatTime(startTime(position));
            if (active) timestamp = ui("player.playing_timestamp", "time", timestamp);
            row.bind(cue, timestamp, active, cue.hasTranslation() && session.needsTranslation(cue));
            int background = active || position == selectedTranscriptRow
                    ? PlayerAppearance.color(MainActivity.this, R.attr.playerSelection) : Color.TRANSPARENT;
            if (cue == highlightedTranslationCue) {
                GradientDrawable highlight = new GradientDrawable();
                highlight.setColor(background);
                highlight.setStroke(dp(2), PlayerAppearance.color(MainActivity.this, R.attr.playerIconWarning));
                row.setBackground(highlight);
            } else {
                row.setBackgroundColor(background);
            }
            boolean showMenu = !session.busy && (selectedTranscriptRow >= 0
                    ? position == selectedTranscriptRow : active);
            more.setVisibility(showMenu ? View.VISIBLE : View.GONE);
            more.setContentDescription(ui("transcript.edit_at", "time", TranscriptParser.formatTime(cue.startMs)));
            more.setOnClickListener(v -> {
                if (isCurrentSentence(position, cue)) editTranscriptRow(position);
            });
            row.setOnClickListener(v -> {
                if (position < session.cues.size() && session.cues.get(position) == cue) {
                    selectTranscriptRow(position);
                }
            });
            row.setOnLongClickListener(v -> isCurrentSentence(position, cue) && editTranscriptRow(position));
            return row;
        }
    }

    private SeekBar volumeField(LinearLayout form, String label, int value) {
        return percentageField(form, label, value, 1);
    }

    private SeekBar percentageField(LinearLayout form, String label, int value, int step) {
        TextView volumeLabel = new TextView(this);
        volumeLabel.setTextSize(settings.textSize(14));
        LinearLayout heading = row(form);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(settings.textSize(16));
        name.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorPrimary));
        heading.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        volumeLabel.setPaddingRelative(dp(8), 0, 0, 0);
        volumeLabel.setGravity(Gravity.END);
        volumeLabel.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorPrimary));
        heading.addView(volumeLabel, new LinearLayout.LayoutParams(-2, -2));
        java.util.function.IntConsumer showValue = progress -> volumeLabel.setText(
                step == 1 && progress == 0 ? ui("player.mute") : progress * step + "%");
        SeekBar seek = new SeekBar(this);
        seek.setMax(100 / step);
        seek.setProgress(value / step);
        seek.setMinimumHeight(dp(48));
        showValue.accept(seek.getProgress());
        seek.setContentDescription(label);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                showValue.accept(progress);
                if (bar.getTag() instanceof Runnable) ((Runnable) bar.getTag()).run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        form.addView(seek);
        return seek;
    }

    private void addLabel(LinearLayout form, String label) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(settings.textSize(12));
        form.addView(text);
    }

    private final Runnable taskClock = this::updateTaskClock;
    private boolean taskClockScheduled;

    private static String joinTaskSummary(String label, String time) {
        if (TextUtils.isEmpty(label)) return time;
        return TextUtils.isEmpty(time) ? label : label + " · " + time;
    }

    private String runningTaskSummary() {
        VideoSession.TaskProgress taskProgress = session.translationProgress;
        String label = taskProgress == null ? work.status() : taskProgress.label();
        VideoSession.Task task = session.runningTask;
        if (task != null && (TextUtils.isEmpty(label) || label.equals(task.runningLabel))) {
            label = ui(task == VideoSession.Task.TRANSCRIPT ? "task.creating_transcript" : "task.translating");
        }
        String elapsed = ModelTaskTiming.total(session.taskTiming.snapshot());
        String analysis = session.runningAnalysisSummary(elapsed, interfaceLanguages);
        String summary = analysis == null ? joinTaskSummary(displayFailure(label), elapsed) : analysis;
        return joinTaskSummary(summary, displayFailure(session.remainingTaskTime()));
    }

    private String analysisOutcomeLabel(String outcome) {
        switch (outcome) {
            case "Qwen hết thời gian xử lý trên CPU": return ui("task.qwen_cpu_timeout");
            case "Hoàn tất một phần": return ui("task.partial_completion");
            default: return displayFailure(outcome);
        }
    }

    final class TaskPage extends android.app.Dialog {
        final LinearLayout content = form();
        final LinearLayout footer;
        final TextView title, percent, summary, info, diagnostics;
        final ProgressBar bar;
        final ScrollView scroll = new ScrollView(MainActivity.this);
        private final String build = new AppBuildInfo(MainActivity.this).versionSummary + " · " + BuildConfig.BUILD_TYPE;
        private AlertDialog confirmation;
        private Runnable tick;

        TaskPage(String label, String name) {
            super(MainActivity.this, lightTheme ? android.R.style.Theme_Material_Light_NoActionBar
                    : android.R.style.Theme_Material_NoActionBar);
            LinearLayout page = column();
            page.setBackgroundColor(PlayerAppearance.color(MainActivity.this, android.R.attr.colorBackground));
            android.view.Window window = getWindow();
            if (window != null) {
                androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false);
                androidx.core.view.WindowInsetsControllerCompat bars =
                        androidx.core.view.WindowCompat.getInsetsController(window, window.getDecorView());
                bars.setAppearanceLightStatusBars(lightTheme);
                bars.setAppearanceLightNavigationBars(lightTheme);
            }
            ViewCompat.setOnApplyWindowInsetsListener(page, MainActivity::applySystemInsets);
            android.widget.ImageButton more = new android.widget.ImageButton(MainActivity.this);
            more.setImageResource(R.drawable.ic_control_more);
            more.setImageTintList(PlayerAppearance.controlIconTint(MainActivity.this));
            more.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            more.setContentDescription(ui("common.options"));
            more.setOnClickListener(this::menu);
            PlayerAppearance.addPageHeader(page, settings, ui("task.details"), this::dismiss,
                    heading -> heading.setTextSize(settings.textSize(20)), more);
            content.setPadding(dp(16), 0, dp(16), dp(12));
            scroll.addView(content);
            page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            LinearLayout overview = card();
            LinearLayout top = row(overview);
            top.setGravity(Gravity.CENTER_VERTICAL);
            title = heading(top, label);
            title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            percent = heading(top, "");
            percent.setTextSize(settings.textSize(28));
            percent.setPaddingRelative(dp(8), 0, 0, 0);
            percent.setTextColor(PlayerAppearance.color(MainActivity.this, R.attr.playerButtonAccentInk));
            bar = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            overview.addView(bar, new LinearLayout.LayoutParams(-1, dp(8)));
            summary = taskDetailText(overview);
            summary.setCompoundDrawablePadding(dp(8));
            info = taskDetailText(card());
            info.setText(name);
            info.setTextIsSelectable(true);
            diagnostics = taskDetailSection(card(), ui("task.diagnostics"));
            diagnostics.setTextIsSelectable(true);
            footer = row(page);
            footer.setGravity(Gravity.CENTER);
            footer.setPadding(dp(12), dp(8), dp(12), dp(8));
            setContentView(page);
            setOnDismissListener(d -> {
                if (tick != null) main.removeCallbacks(tick);
                if (confirmation != null) confirmation.dismiss();
                if (taskPage == this) taskPage = null;
            });
        }

        @Override public void show() {
            if (taskPage != null && taskPage != this) taskPage.dismiss();
            taskPage = this;
            super.show();
            android.view.Window window = getWindow();
            if (window != null) window.setLayout(-1, -1);
        }

        void watch(Runnable update) {
            tick = update;
            show();
            update.run();
        }

        LinearLayout card() {
            LinearLayout card = column();
            PlayerAppearance.styleSurface(card, PlayerAppearance.color(MainActivity.this, R.attr.playerButtonSurface),
                    settings.hasRaisedControls());
            card.setPadding(dp(12), dp(8), dp(12), dp(8));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(12);
            content.addView(card, params);
            return card;
        }

        TextView heading(LinearLayout parent, String label) {
            TextView text = taskDetailText(parent);
            text.setTextSize(settings.textSize(16));
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setText(label);
            return text;
        }

        void update(String message, int progress, String details) {
            summary.setText(message);
            percent.setVisibility(progress < 0 ? View.GONE : View.VISIBLE);
            bar.setIndeterminate(progress < 0);
            if (progress < 0) percent.setText("");
            if (progress >= 0) {
                int value = Math.min(100, progress);
                percent.setText(java.text.NumberFormat.getPercentInstance().format(value / 100d));
                bar.setProgress(value);
            }
            diagnostics.setText(TextUtils.isEmpty(details) ? build : details + "\n\n" + build);
        }

        void action(String label, Runnable run) {
            button(footer, label, run);
        }

        void stop(String label, Runnable run) {
            Button stop = iconButton(footer, R.drawable.ic_control_stop, label, false, null);
            stop.setForegroundTintList(PlayerAppearance.IconRole.DELETE.tint(MainActivity.this));
            stop.setOnClickListener(v -> {
                confirmation = new PlayerAppearance.DialogBuilder(MainActivity.this, settings)
                        .setTitle(label).setMessage(title.getText() + "\n" + info.getText())
                        .setNegativeButton(ui("common.cancel"), null)
                        .setPositiveButton(label, (d, w) -> {
                            if (isShowing() && stop.getParent() == footer) {
                                stop.setEnabled(false);
                                run.run();
                            }
                        }).create();
                showSheet(confirmation);
                confirmation.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(
                        PlayerAppearance.color(MainActivity.this, R.attr.playerIconDelete));
            });
        }

        private void menu(View anchor) {
            PlayerPopupMenu popup = new PlayerPopupMenu(anchor, settings);
            String report = title.getText() + " " + percent.getText() + "\n" + info.getText()
                    + "\n" + summary.getText() + "\n\n" + diagnostics.getText();
            popup.add(ui("task.copy_diagnostics")).setOnMenuItemClickListener(item -> {
                android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                if (clipboard == null) return false;
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText(ui("task.diagnostics"), report));
                Toast.makeText(MainActivity.this, ui("task.diagnostics_copied"), Toast.LENGTH_SHORT).show();
                return true;
            });
            popup.add(ui("task.share_log")).setOnMenuItemClickListener(item -> {
                Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report);
                startActivity(Intent.createChooser(share, ui("task.share_log")));
                return true;
            });
            popup.show();
        }
    }

    private TaskPage taskPage;

    private void showModelTask(String model) {
        ModelDownloadBackground downloads = work.models.downloads;
        String token = downloads.taskToken();
        TaskPage page = new TaskPage(ui("models.download"), work.models.downloadName(model));
        page.action(ui("common.collapse"), page::dismiss);
        page.stop(ui("common.cancel_task"), () -> {
            if (token.equals(downloads.taskToken()) && downloads.active()) downloads.cancel();
            page.dismiss();
        });
        page.watch(new Runnable() {
            @Override public void run() {
                if (!page.isShowing()) return;
                if (!token.equals(downloads.taskToken()) || !downloads.active()) {
                    page.dismiss();
                    return;
                }
                page.update(displayFailure(downloads.status()), work.models.downloadPercent(model), null);
                main.postDelayed(this, 1000);
            }
        });
    }

    private void showBufferTask() {
        Uri video = currentVideo;
        TaskPage page = new TaskPage(ui("player.buffer_auto"), homeTaskName(video, session.videoName));
        if (waitingForCaptionBuffer) {
            page.action(ui("player.buffer_play_now"), () -> {
                page.dismiss();
                if (waitingForCaptionBuffer && video.equals(currentVideo)) startBufferedPlayback();
            });
            page.stop(ui("player.buffer_cancel_wait"), () -> {
                page.dismiss();
                if (waitingForCaptionBuffer && video.equals(currentVideo)) cancelCaptionPrebuffer();
            });
        } else if (captionBufferAction.getVisibility() == View.VISIBLE) {
            page.action(captionBufferAction.getText().toString(), () -> {
                page.dismiss();
                if (video.equals(currentVideo)) captionBufferAction.performClick();
            });
        } else page.action(ui("common.close"), page::dismiss);
        String issue = captionBufferIssue;
        boolean waiting = waitingForCaptionBuffer;
        page.watch(new Runnable() {
            @Override public void run() {
                if (!page.isShowing()) return;
                if (!video.equals(currentVideo) || captionBufferNoticeRow.getVisibility() != View.VISIBLE
                        || waiting != waitingForCaptionBuffer || !TextUtils.equals(issue, captionBufferIssue)) {
                    page.dismiss();
                    return;
                }
                page.update(captionBufferNotice.getText().toString(), -1, null);
                if (issue != null) page.bar.setVisibility(View.GONE);
                main.postDelayed(this, 1000);
            }
        });
    }

    private void showTaskDetails(VideoWork.Result result, String action, Runnable open) {
        VideoSession.Task task = result == null ? session.runningTask : result.task;
        String id = session.taskTiming.id();
        long openedAt = System.currentTimeMillis();
        Uri taskVideo = result == null ? session.videoUri() : result.video;
        String videoName = result == null ? homeTaskName(session.videoUri(), session.videoName)
                : homeTaskName(result.video, result.name);
        boolean translation = task == VideoSession.Task.TRANSLATION;
        TaskPage dialog = new TaskPage(ui(translation ? "transcript.translate_transcript" : "transcript.create"), videoName);
        LinearLayout steps = dialog.card();
        dialog.heading(steps, ui("task.steps"));
        LinearLayout rows = column();
        steps.addView(rows);
        TextView pipeline = taskDetailText(steps);
        LinearLayout liveSection = dialog.card();
        TextView liveOutput = taskDetailSection(liveSection, ui("task.live_output"));
        liveSection.getChildAt(0).performClick();
        liveOutput.setTextIsSelectable(true);
        LinearLayout diagnosticCard = (LinearLayout) dialog.diagnostics.getParent();
        dialog.content.removeView(diagnosticCard);
        dialog.content.addView(diagnosticCard);
        if (result == null) {
            dialog.action(ui("player.buffer_play_now"), () -> {
                dialog.dismiss();
                if (open != null) open.run();
                if (taskVideo.equals(currentVideo)) startBufferedPlayback();
            });
            dialog.stop(ui(session.isContextTranslationRunning() ? "task.stop_draft" : "task.stop"), () -> {
                if (session.runningTask == task && TextUtils.equals(id, session.taskTiming.id())) {
                    work.cancelWork(UiText.brief(UiText.label(session.isContextTranslationRunning()
                            ? "task.stopped_draft" : "task.stopped")));
                }
            });
        }
        Runnable refresh = new Runnable() {
            private boolean bound;
            @Override public void run() {
                if (!dialog.isShowing() || destroyed) return;
                if (result == null && !TextUtils.equals(id, session.taskTiming.id())) {
                    dialog.dismiss();
                    return;
                }
                boolean running = result == null && session.runningTask == task;
                VideoWork.Result finished = result;
                if (!running && finished == null) {
                    for (VideoWork.Result candidate : work.taskHistory()) {
                        if (candidate.task == task && candidate.video.equals(taskVideo)
                                && candidate.finishedAt >= openedAt) {
                            finished = candidate;
                            break;
                        }
                    }
                }
                String state = finished != null
                        ? ui(finished.failed ? "task.failed" : finished.stopped ? "task.stopped" : "task.completed")
                        : ui(running ? "task.processing" : work.savingResult() ? "task.saving" : "task.ended");
                String analysisOutcome = finished == null
                        ? task == VideoSession.Task.TRANSLATION && !running ? session.analysisOutcome : ""
                        : finished.analysisOutcome;
                if (!analysisOutcome.isEmpty()) state = analysisOutcomeLabel(analysisOutcome);
                String summary = state;
                if (running) {
                    String audio = session.audioProgressLabel();
                    if (audio != null) summary += "\n" + displayFailure(audio);
                }
                if (!analysisOutcome.isEmpty() && finished == null) {
                    summary += "\n" + ui("task.saved_translations", "completed", Integer.toString(session.analysisSavedTranslations))
                            .replace("{total}", Integer.toString(session.analysisTranslationTotal));
                }
                if (running) {
                    VideoSession.TaskProgress progress = session.translationProgress;
                    String elapsed = ModelTaskTiming.total(session.taskTiming.snapshot());
                    String analysis = session.runningAnalysisSummary(elapsed, interfaceLanguages);
                    if (analysis == null) summary += "\n" + ui("timing.total") + " · " + elapsed;
                    if (analysis != null) {
                        summary += "\n" + analysis;
                        if (progress != null && progress.total > 0) {
                            summary += "\n" + ui("task.groups_processed", "progress", progress.completed + "/" + progress.total);
                        }
                    } else if (progress != null) {
                        summary += "\n" + displayFailure(progress.label());
                    } else if (session.progressTotal > 0) {
                        summary += "\n" + ui("task.progress", "progress", session.progressCompleted + "/" + session.progressTotal);
                    }
                    String estimate = displayFailure(session.remainingTaskTime());
                    if (estimate != null) summary += "\n" + estimate;
                } else if (finished != null) {
                    summary += "\n" + ui("task.finished_at") + " · " + ModelTaskTiming.formatTime(finished.finishedAt);
                    String count = displayFailure(finished.countLabel());
                    if (count != null) summary += "\n" + count;
                }
                int completed = finished == null ? session.taskDetailCompleted() : finished.completed;
                int total = finished == null ? session.taskDetailTotal() : finished.total;
                int percent = total > 0 ? TaskDetails.percent(completed, total)
                        : running ? session.backgroundProgress() : -1;
                if (finished != null && !finished.failed && !finished.stopped && total == 0) percent = 100;
                if (finished == null) {
                    pipeline.setText(displayFailure(session.taskPipelineSummary(running)));
                } else if (task == VideoSession.Task.TRANSLATION) {
                    String progress = finished.total > 0
                            ? ui("task.sentences_progress", "progress", finished.completed + "/" + finished.total)
                            : ui(finished.stopped ? "task.stopped" : "task.incomplete");
                    pipeline.setText(getString(R.string.task_pipeline, ui("timing.sentence_translation"), progress,
                            ui("task.save_results"), displayFailure(finished.translationSaveStatus())));
                } else {
                    pipeline.setText(getString(R.string.text_with_status_icon, finished.failed ? "! " : "✓ ", state));
                }
                java.util.Map<String, Long> timing = finished == null ? session.taskTiming.snapshot() : finished.timing;
                String active = running ? session.taskTiming.activeStage() : null;
                int index = 0;
                for (java.util.Map.Entry<String, Long> entry : timing.entrySet()) {
                    if (index == rows.getChildCount()) {
                        LinearLayout line = row(rows);
                        line.setGravity(Gravity.CENTER_VERTICAL);
                        taskDetailText(line).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                        taskDetailText(line);
                    }
                    LinearLayout line = (LinearLayout) rows.getChildAt(index++);
                    boolean current = entry.getKey().equals(active);
                    TextView label = (TextView) line.getChildAt(0);
                    label.setTypeface(current ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    label.setText(displayFailure(ModelTaskTiming.stageLabel(entry.getKey())));
                    label.setCompoundDrawablePadding(dp(8));
                    boolean interrupted = finished != null && (finished.failed || finished.stopped);
                    PlayerAppearance.StatusIcon marker = current ? PlayerAppearance.StatusIcon.WORKING
                            : interrupted ? PlayerAppearance.StatusIcon.NEUTRAL : PlayerAppearance.StatusIcon.SUCCESS;
                    marker.apply(label);
                    ((TextView) line.getChildAt(1)).setText(android.text.format.DateUtils.formatElapsedTime(entry.getValue() / 1000));
                }
                if (rows.getChildCount() > index) rows.removeViews(index, rows.getChildCount() - index);
                pipeline.setVisibility(timing.isEmpty() || translation ? View.VISIBLE : View.GONE);
                String details = finished == null ? session.taskDiagnostics(running) : finished.diagnostics;
                String[] metadata = details.split("\n", 3);
                String config = metadata[0];
                if (metadata.length > 1 && metadata[1].contains(UiText.label("settings.language"))) {
                    config += "\n" + metadata[1];
                }
                dialog.info.setText(config.isEmpty() ? videoName
                        : ui("task.video_config", "video", videoName, "config", displayFailure(config)));
                PlayerAppearance.StatusIcon statusIcon = running ? PlayerAppearance.StatusIcon.WORKING
                        : finished == null ? PlayerAppearance.StatusIcon.NEUTRAL
                        : finished.failed ? PlayerAppearance.StatusIcon.ERROR
                        : finished.stopped ? PlayerAppearance.StatusIcon.WARNING : PlayerAppearance.StatusIcon.SUCCESS;
                statusIcon.apply(dialog.summary);
                if (finished != null && finished.failed) {
                    String last = details.substring(details.lastIndexOf('\n') + 1);
                    summary += "\n" + displayFailure(last);
                    if (!translation && !details.contains("task.asr_no_audio")) summary += "\n" + ui("task.check_recognition");
                }
                if (!running && !timing.isEmpty()) summary += "\n" + ui("timing.total") + " · " + ModelTaskTiming.total(timing);
                dialog.update(summary, percent, displayFailure(details.trim()) + "\n\n"
                        + pipeline.getText() + "\n" + displayFailure(ModelTaskTiming.details(timing, active)));
                dialog.bar.setVisibility(running || percent >= 0 ? View.VISIBLE : View.GONE);
                if (!running && !bound) {
                    dialog.footer.removeAllViews();
                    bound = finished != null || !work.savingResult();
                    VideoWork.Result saved = finished;
                    if (saved != null && canResumeVideo(saved.video)) {
                        if (saved.failed || saved.stopped) {
                            dialog.action(ui("common.retry"), () -> {
                                dialog.dismiss();
                                openTaskResult(saved, true, false);
                            });
                            dialog.action(ui("models.manage"), () -> {
                                dialog.dismiss();
                                showModels(translation ? ModelTab.TRANSLATION : ModelTab.RECOGNITION, MainActivity.this::closeSettings);
                            });
                        } else {
                            dialog.action(ui("task.result_action"), () -> {
                                dialog.dismiss();
                                openTaskResult(saved);
                            });
                            dialog.action(ui("player.play_video"), () -> {
                                dialog.dismiss();
                                openTaskResult(saved, false, true);
                            });
                        }
                    } else if (open != null) dialog.action(action, () -> { dialog.dismiss(); open.run(); });
                    else dialog.action(ui("common.close"), dialog::dismiss);
                }
                String live = running ? displayFailure(session.liveModelResponse()) : null;
                String preview = running && (translation || session.hasTranscriptPreview())
                        ? TaskDetails.preview(session.cues, translation, live) : live;
                if (!running && result == null && session.finishedModelResponse() != null) {
                    preview = ui("task.live_finished") + "\n\n" + displayFailure(session.finishedModelResponse());
                }
                liveSection.setVisibility(preview == null ? View.GONE : View.VISIBLE);
                String displayedPreview = preview;
                if (!TextUtils.equals(liveOutput.getText(), displayedPreview)) liveOutput.setText(displayedPreview);
                if (running || !bound || (finished != null && finished.savingTranslation)) {
                    main.postDelayed(this, live == null ? 1_000 : 500);
                }
            }
        };
        dialog.watch(refresh);
    }

    TextView taskDetailText(LinearLayout content) {
        TextView text = new TextView(this);
        text.setTextSize(settings.textSize(14));
        text.setPadding(0, dp(4), 0, dp(4));
        content.addView(text);
        return text;
    }

    private TextView taskDetailSection(LinearLayout content, String title) {
        TextView heading = taskDetailText(content);
        heading.setMinHeight(dp(48));
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView details = taskDetailText(content);
        details.setVisibility(View.GONE);
        heading.setText(getString(R.string.section_collapsed, title));
        heading.setOnClickListener(view -> {
            boolean show = details.getVisibility() != View.VISIBLE;
            details.setVisibility(show ? View.VISIBLE : View.GONE);
            heading.setText(getString(show ? R.string.section_expanded : R.string.section_collapsed, title));
        });
        return details;
    }

    private void scheduleTaskClock() {
        if (started && session.runningTask != null && !taskClockScheduled) {
            taskClockScheduled = true;
            main.postDelayed(taskClock, 1_000);
        }
    }

    private void updateTaskClock() {
        taskClockScheduled = false;
        if (!started || session.runningTask == null) return;
        if (hasVideo) {
            String summary = runningTaskSummary();
            if (!TextUtils.equals(progressLabel.getText(), summary)) progressLabel.setText(summary);
        } else {
            home.setRemaining(displayFailure(session.remainingTaskTime()));
        }
        scheduleTaskClock();
    }

    private boolean statusLowSpace;

    private void showStatus(String message) {
        main.removeCallbacks(hideStatus);
        statusLowSpace = StorageSpace.isLowSpace(message);
        status.setText(displayFailure(message));
        if (UiText.isBrief(message)) main.postDelayed(hideStatus, STATUS_TIMEOUT_MS);
        refreshStatusVisibility();
    }

    private void refreshStatusVisibility() {
        boolean busy = session.busy;
        if ((!hasVideo && session.runningTask != null)
                || (hasVideo && orientation == Configuration.ORIENTATION_LANDSCAPE && !controlsAreVisible())) {
            feedback.setVisibility(View.GONE);
            return;
        }
        boolean showProgressLabel = busy && progressLabel.length() > 0;
        progressLabel.setVisibility(showProgressLabel ? View.VISIBLE : View.GONE);
        boolean showMessage = !showProgressLabel && status.length() > 0
                && (!hasVideo || busy || controlsAreVisible());
        status.setVisibility(showMessage ? View.VISIBLE : View.GONE);
        boolean landscapeDetails = showMessage && !busy && orientation == Configuration.ORIENTATION_LANDSCAPE;
        boolean lowSpace = showMessage && !busy && statusLowSpace;
        statusDetails.setVisibility(landscapeDetails ? View.VISIBLE : View.GONE);
        dismissStatus.setVisibility(showMessage && !busy ? View.VISIBLE : View.GONE);
        manageStorageStatus.setVisibility(lowSpace && !landscapeDetails
                ? View.VISIBLE : View.GONE);
        feedback.setVisibility(showMessage || progress.getVisibility() == View.VISIBLE
                ? View.VISIBLE : View.GONE);
    }

    private boolean controlsAreVisible() {
        return playerView.isControllerFullyVisible();
    }

    private void showPlaybackControls() {
        if (!hasVideo || destroyed) return;
        playerView.showController();
        setCenterControlsVisible(true);
        updateChromeVisibility();
        scheduleControlHide();
    }

    private void hidePlaybackControls() {
        if (!canHideControls()) return;
        if (keepsPlaybackBarVisible() && centerPlaybackControls != null) {
            setCenterControlsVisible(false);
        } else {
            playerView.hideController();
        }
    }

    private void setCenterControlsVisible(boolean visible) {
        int visibility = visible ? View.VISIBLE : View.INVISIBLE;
        if (centerPlaybackControls != null) centerPlaybackControls.setVisibility(visibility);
        if (playbackControlsScrim != null) playbackControlsScrim.setVisibility(visibility);
    }

    private boolean keepsPlaybackBarVisible() {
        return transcriptPanel.isShown() || (!fullscreen && orientation != Configuration.ORIENTATION_LANDSCAPE);
    }

    private void scheduleControlHide() {
        main.removeCallbacks(hideControls);
        if (controlsAreVisible() && canHideControls()) main.postDelayed(hideControls, CONTROLS_TIMEOUT_MS);
    }

    private boolean canHideControls() {
        AccessibilityManager accessibility = getSystemService(AccessibilityManager.class);
        return started && hasVideo && player.isPlaying() && hasWindowFocus()
                && settingsScreen == null && !touchingControls
                && (accessibility == null || !accessibility.isTouchExplorationEnabled());
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchingControls = true;
                main.removeCallbacks(hideControls);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchingControls = false;
                scheduleControlHide();
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        touchingControls = false;
        if (playerView != null) scheduleControlHide();
        if (focused) refreshTelegramSettings();
    }

    private void showVideoFileInfo() {
        if (hasVideo && currentVideo != null) {
            showVideoFileInfo(currentVideo, title.getText().toString());
        }
    }

    private void showVideoFileInfo(Uri video, String name) {

        LinearLayout details = form();
        String scheme = video.getScheme();
        String path = "file".equals(scheme) ? video.getPath() : null;
        File localFile = path == null ? null : new File(path);
        boolean saved = localFile != null && new File(getFilesDir(), "saved_videos").equals(localFile.getParentFile());
        String telegramAddress = saved ? videoStore.telegramPostAddress(localFile) : null;
        String address = path == null ? video.toString() : path;
        if (telegramAddress != null) address = telegramAddress;
        String source = "file_info.local";
        if (saved) {
            source = "Telegram".equals(videoStore.sourceLabel(localFile))
                    ? "file_info.telegram" : "file_info.saved";
        } else if ("https".equals(scheme) || "http".equals(scheme)) {
            source = "file_info.online";
        }

        addCopyableFileInfo(details, "file_info.name", name, "file_info.copy_name", false);
        boolean current = video.equals(currentVideo);
        long duration = current ? player.getDuration() : sessionStore.recentDuration(video);
        if (duration > 0) addFileInfo(details, "file_info.duration",
                android.text.format.DateUtils.formatElapsedTime(duration / 1000));
        androidx.media3.common.VideoSize size = player.getVideoSize();
        if (current && size.width > 0 && size.height > 0) {
            addFileInfo(details, "file_info.resolution", size.width + " × " + size.height);
        }
        LinearLayout sizeRow = column();
        sizeRow.setVisibility(View.GONE);
        details.addView(sizeRow);
        addFileInfo(details, "file_info.source", ui(source));
        addCopyableFileInfo(details, "file_info.address", address, "file_info.copy_address", true);
        if ("file".equals(scheme) || "content".equals(scheme)) {
            VideoContainingFolder folder = VideoContainingFolder.from(video, localFile);
            if (folder != null) {
                addCopyableFileInfo(details, "file_info.folder", folder.path,
                        "file_info.copy_folder", true);
            }
            if (folder != null && folder.location != null) {
                Button openFolder = button(row(details), ui("file_info.open_folder"),
                        () -> openVideoContainingFolder(folder));
                openFolder.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_file_info_folder, 0, 0, 0);
                TextViewCompat.setCompoundDrawableTintList(openFolder, PlayerAppearance.IconRole.NEUTRAL.tint(this));
                openFolder.setCompoundDrawablePadding(dp(PlayerAppearance.CONTROL_GAP_DP));
            } else {
                taskDetailText(details).setText(ui(folder == null
                        ? "file_info.folder_unknown" : "file_info.folder_unavailable"));
            }
        }

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int inset = dp(PlayerAppearance.HORIZONTAL_INSET_DP);
        header.setPaddingRelative(inset, dp(8), inset, 0);
        TextView heading = new TextView(this);
        heading.setText(ui("file_info.title"));
        heading.setTextSize(settings.textSize(20));
        heading.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorPrimary));
        ViewCompat.setAccessibilityHeading(heading, true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));

        android.widget.ImageButton close = new android.widget.ImageButton(this);
        close.setContentDescription(ui("file_info.close"));
        close.setImageResource(R.drawable.ic_file_info_close);
        close.setImageTintList(PlayerAppearance.IconRole.NEUTRAL.tint(this));
        close.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            close.setBackgroundResource(ripple.resourceId);
        } else {
            close.setBackground(null);
        }
        int target = dp(PlayerAppearance.MIN_TOUCH_DP);
        header.addView(close, new LinearLayout.LayoutParams(target, target));
        AlertDialog dialog = sheet(ui("file_info.title"), details).setCustomTitle(header).create();
        close.setOnClickListener(view -> dialog.dismiss());
        PlayerAppearance.showDialog(dialog, settings);
        storageIo.execute(() -> {
            long bytes = videoFileSize(video, localFile);
            if (bytes < 0) return;
            main.post(() -> {
                if (destroyed || !dialog.isShowing()) return;
                addFileInfo(sizeRow, "file_info.size", storageSize(bytes));
                sizeRow.setVisibility(View.VISIBLE);
            });
        });
    }

    private void openVideoContainingFolder(VideoContainingFolder folder) {
        Intent browse = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, folder.location);
        try {
            folderBrowser.launch(browse);
        } catch (android.content.ActivityNotFoundException | SecurityException ignored) {
            Toast.makeText(this, ui("file_info.folder_unavailable"), Toast.LENGTH_SHORT).show();
        }
    }

    private long videoFileSize(Uri video, File localFile) {
        try {
            if (localFile != null) return localFile.isFile() ? localFile.length() : -1;
            if (!"content".equals(video.getScheme())) return -1;
            try (android.database.Cursor cursor = getContentResolver().query(video,
                    new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int size = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE);
                    if (size >= 0 && !cursor.isNull(size)) return cursor.getLong(size);
                }
            }
        } catch (RuntimeException unavailable) {
            return -1;
        }
        return -1;
    }

    private void addFileInfo(LinearLayout details, String labelKey, String value) {
        LinearLayout line = row(details);
        line.setGravity(Gravity.TOP);
        TextView label = new TextView(this);
        label.setText(ui(labelKey));
        label.setTextSize(settings.textSize(14));
        label.setTextColor(PlayerAppearance.color(this, android.R.attr.textColorSecondary));
        label.setPaddingRelative(0, dp(4), dp(PlayerAppearance.CONTROL_GAP_DP), dp(4));
        line.addView(label, new LinearLayout.LayoutParams(0, -2, 1));

        TextView data = new TextView(this);
        data.setText(value);
        data.setTextSize(settings.textSize(14));
        data.setGravity(Gravity.END);
        data.setPadding(0, dp(4), 0, dp(4));
        line.addView(data, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void addCopyableFileInfo(LinearLayout details, String labelKey, String value,
                                     String copyKey, boolean collapsible) {
        if (TextUtils.isEmpty(value)) return;
        LinearLayout heading = row(details);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = new TextView(this);
        label.setText(ui(labelKey));
        label.setTextSize(settings.textSize(14));
        label.setTypeface(null, Typeface.BOLD);
        heading.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        iconButton(heading, R.drawable.ic_control_copy, ui(copyKey), false, () -> {
            android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
            if (clipboard == null) return;
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(ui(labelKey), value));
            if (android.os.Build.VERSION.SDK_INT < 33) {
                String copiedKey;
                switch (copyKey) {
                    case "file_info.copy_address":
                        copiedKey = "file_info.address_copied";
                        break;
                    case "file_info.copy_folder":
                        copiedKey = "file_info.folder_copied";
                        break;
                    default:
                        copiedKey = "file_info.name_copied";
                }
                Toast.makeText(this, ui(copiedKey), Toast.LENGTH_SHORT).show();
            }
        });

        if (!collapsible) {
            taskDetailText(details).setText(value);
            return;
        }
        LinearLayout addressRow = row(details);
        addressRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView data = taskDetailText(addressRow);
        data.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        data.setText(value);
        data.setMaxLines(2);
        data.setEllipsize(TextUtils.TruncateAt.END);
        android.widget.ImageView chevron = new android.widget.ImageView(this);
        chevron.setImageResource(R.drawable.ic_home_chevron);
        chevron.setImageTintList(PlayerAppearance.IconRole.NEUTRAL.tint(this));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chevron.setVisibility(View.INVISIBLE);
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(dp(16), dp(16));
        chevronParams.setMarginStart(dp(PlayerAppearance.CONTROL_GAP_DP));
        addressRow.addView(chevron, chevronParams);
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            addressRow.setBackgroundResource(ripple.resourceId);
        }
        addressRow.setOnClickListener(view -> {
            boolean expand = data.getMaxLines() == 2;
            data.setMaxLines(expand ? Integer.MAX_VALUE : 2);
            data.setEllipsize(expand ? null : TextUtils.TruncateAt.END);
        });
        addressRow.setClickable(false);
        addressRow.setFocusable(false);
        data.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            android.text.Layout layout = data.getLayout();
            if (layout == null || layout.getLineCount() == 0) return;
            boolean expanded = data.getMaxLines() > 2;
            boolean canToggle = expanded || layout.getEllipsisCount(layout.getLineCount() - 1) > 0;
            chevron.setVisibility(canToggle ? View.VISIBLE : View.INVISIBLE);
            boolean rtl = addressRow.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
            chevron.setRotation(expanded == rtl ? 90 : -90);
            addressRow.setClickable(canToggle);
            addressRow.setFocusable(canToggle);
            addressRow.setContentDescription(canToggle ? value : null);
            data.setImportantForAccessibility(canToggle ? View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            ViewCompat.replaceAccessibilityAction(addressRow,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                    canToggle ? ui(expanded ? "file_info.collapse_address" : "file_info.expand_address") : null, null);
        });
    }

    private void updateVideoTitleFrame() {
        title.setClickable(!hasVideo || currentVideo != null);
        title.setFocusable(title.isClickable());
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) title.getLayoutParams();
        int height = hasVideo ? dp(48) : ViewGroup.LayoutParams.WRAP_CONTENT;
        if (params.height == height) return;
        if (hasVideo) {
            title.setPaddingRelative(dp(12), 0, dp(12), 0);
            title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        } else {
            title.setPaddingRelative(dp(8), 0, dp(4), 0);
            title.setEllipsize(TextUtils.TruncateAt.END);
        }
        params.height = height;
        title.setLayoutParams(params);
    }

    private void updateChromeVisibility() {
        updateVideoTitleFrame();
        boolean visible = controlsAreVisible();
        chrome.setVisibility(!hasVideo || visible ? View.VISIBLE : View.GONE);
        playerBack.setVisibility(hasVideo ? View.VISIBLE : View.GONE);
        boolean showingHomeLogo = title.getCompoundDrawablesRelative()[0] != null;
        if (showingHomeLogo == hasVideo) {
            setUtilityIcon(optionsMenu, hasVideo ? R.drawable.ic_control_more : R.drawable.ic_control_settings);
            describeControl(optionsMenu, ui(hasVideo ? "common.options" : "settings.title"));
            int inset = dp(hasVideo ? PlayerAppearance.HORIZONTAL_INSET_DP : PlayerHomeView.HORIZONTAL_INSET_DP);
            chrome.setPaddingRelative(inset, 0, inset, 0);
            title.setPaddingRelative(hasVideo ? dp(8) : 0, 0, dp(4), 0);
            title.setCompoundDrawablesRelative(hasVideo ? null : homeLogo, null, null, null);
            ViewCompat.replaceAccessibilityAction(title,
                    androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                    hasVideo ? null : ui("home.open_app_info"), null);
            title.setTypeface(null, hasVideo ? Typeface.NORMAL : Typeface.BOLD);
            if (!hasVideo) title.setPaddingRelative(dp(20), 0, dp(4), 0);
        }
        playerView.setVisibility(hasVideo ? View.VISIBLE : View.INVISIBLE);
        fitPortraitVideo();
        updatePlaybackLanguages();
        shortcuts.setVisibility(hasVideo && visible ? View.VISIBLE : View.GONE);
        actions.setVisibility(hasVideo && visible && !session.busy
                ? View.VISIBLE : View.GONE);
        refreshStatusVisibility();
    }

    private void updatePlaybackLanguages() {
        if (hasVideo) {
            String source = session.sourceLanguage;
            if (source == null || "auto".equals(source)) {
                source = captionSourceLanguage(bufferedAudioTrack());
            }
            String target = session.targetLanguage == null ? settings.targetLanguage : session.targetLanguage;
            playbackLanguages.setLanguages(source, target);
        }
        playbackLanguages.updateVisibility(player, hasVideo, waitingForCaptionBuffer);
    }

    private void updateTranslationNoticeVisibility() {
        boolean showMissing = !settings.automaticCaptionBuffer && !transcriptPanel.isShown()
                && !session.busy && missingTranslationNotice.length() > 0
                && skippedTranslationVersion != session.transcriptVersion();
        missingTranslationNotice.setVisibility(showMissing ? View.VISIBLE : View.GONE);
        repairMissingTranslation.setVisibility(showMissing ? View.VISIBLE : View.GONE);
        repairMissingTranslation.setText(transcriptMissing.getText());
        skipMissingTranslation.setVisibility(showMissing
                ? View.VISIBLE : View.GONE);
    }

    void requestWorkNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("askedWorkNotifications", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("askedWorkNotifications", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
    }

    private void updateControls(String message) {
        if (recognitionRetryRequest == openRequest && session.audioTracksScanned) {
            recognitionRetryRequest = -1;
            if (!session.busy && hasVideo && !session.tracks.isEmpty()) chooseTrack();
        }
        boolean hasCues = !session.cues.isEmpty();
        refreshTranscript();
        boolean translated = session.targetLanguage != null;
        boolean busy = session.busy;
        if (busy) requestWorkNotifications();
        empty.setVisibility(hasVideo ? View.GONE : View.VISIBLE);
        updateHomeTask();
        primary.setEnabled(hasCues || !session.tracks.isEmpty());
        primary.setVisibility(settings.automaticCaptionBuffer && hasCues ? View.GONE : View.VISIBLE);
        updateTranslationNoticeVisibility();
        PlayerAppearance.setLeadingIcon(primary,
                hasCues ? R.drawable.ic_control_translate : R.drawable.ic_control_generate,
                PlayerAppearance.primaryIconTint(this, PlayerAppearance.IconRole.TRANSCRIPT, settings), 0);
        primary.setCompoundDrawablePadding(dp(8));
        primary.setText(hasCues ? ui(translated ? "transcript.retranslate" : "transcript.translate")
                : ui("transcript.create"));
        jumpToTranslation.setVisibility(activeTranslationRow() >= 0 ? View.VISIBLE : View.GONE);
        describeControl(jumpToTranslation, session.isContextTranslationRunning()
                ? ui("player.jump_to_processing_group") : ui("player.jump_to_translation"));
        cancel.setVisibility(busy ? View.VISIBLE : View.GONE);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        VideoSession.TaskProgress taskProgress = session.runningTask == VideoSession.Task.TRANSLATION
                ? session.translationProgress : null;
        String progressText = session.runningTask == null ? null : runningTaskSummary();
        scheduleTaskClock();
        if (!TextUtils.equals(progressLabel.getText(), progressText == null ? "" : progressText)) {
            progressLabel.setText(progressText);
        }
        int total = taskProgress == null ? session.progressTotal : taskProgress.total;
        progress.setIndeterminate(total == 0);
        if (total > 0) {
            progress.setMax(total);
            progress.setProgress(taskProgress == null ? session.progressCompleted : taskProgress.completed);
        }
        if (message != null) {
            showStatus(message);
            if (!busy || (session.isContextTranslationRunning()
                    && savedTranscriptVersion != session.transcriptVersion())) savePlaybackSession();
        }
        updateChromeVisibility();
        transcript.setEnabled(hasCues);
        subtitlesButton.setEnabled(hasVideo);
        speechButton.setEnabled(hasVideo);
        if ((!hasVideo || !hasCues) && transcriptPanel.isShown()) setTranscriptVisible(false);
        if (!translated && !settings.automaticCaptionBuffer) {
            if (display == CueTimeline.Mode.TRANSLATION) display = CueTimeline.Mode.SOURCE;
        }
        if (!settings.automaticCaptionBuffer && (!hasCues || (read == CueTimeline.Mode.TRANSLATION && !translated))) {
            read = CueTimeline.Mode.OFF;
        } else if (!busy) {
            String unavailable = speechUnavailable(read);
            if (!unavailable.isEmpty()) {
                read = CueTimeline.Mode.OFF;
                showStatus(unavailable);
            }
        }
        applyVideoVolume();
        updateModeIcon(subtitlesButton, R.drawable.ic_control_captions, ui("player.subtitles"), display);
        updateModeIcon(speechButton, read == CueTimeline.Mode.OFF ? R.drawable.ic_control_mute
                : R.drawable.ic_control_voice, ui("transcript.speak"), read);
        labelModeAction(subtitlesButton, hasVideo ? modeLabels().get(nextMode(false).ordinal()) : null);
        labelModeAction(speechButton, hasVideo ? modeLabels().get(nextMode(true).ordinal()) : null);
        if (speech != null) sync();
    }

    private void applyVideoVolume() {
        if (destroyed) return;
        boolean speaking = read != CueTimeline.Mode.OFF
                && ((speech != null && speech.isSpeaking()) || (bufferedSpeech != null && bufferedSpeech.isSpeaking()));
        player.setVolume(speaking ? 0f : settings.sourceVolume / 100f);
    }

    private String speechUnavailable(CueTimeline.Mode mode) {
        if (mode == CueTimeline.Mode.OFF) return "";
        if (mode == CueTimeline.Mode.TRANSLATION) {
            boolean needsSourceVoice = false;
            boolean needsTargetVoice = false;
            for (TranscriptCue cue : session.cues) {
                if (!cue.hasTranslation()) continue;
                if (cue.translationOrigin == TranscriptCue.TranslationOrigin.ORIGINAL) {
                    needsSourceVoice = true;
                } else {
                    needsTargetVoice = true;
                }
                if (needsSourceVoice && needsTargetVoice) break;
            }
            if (!needsSourceVoice && !needsTargetVoice) {
                if (!settings.automaticCaptionBuffer) return ui("player.no_translation_to_read");
                String target = session.targetLanguage == null ? settings.targetLanguage : session.targetLanguage;
                return supportsPlaybackVoice(target) ? "" : missingSpeechVoice(target);
            }
            if ((needsSourceVoice && supportsPlaybackVoice(session.sourceLanguage))
                    || (needsTargetVoice && supportsPlaybackVoice(session.targetLanguage))) return "";
            if (needsSourceVoice && needsTargetVoice) return ui("player.no_matching_voice");
            return missingSpeechVoice(needsSourceVoice ? session.sourceLanguage : session.targetLanguage);
        }
        String language = session.sourceLanguage == null && settings.automaticCaptionBuffer
                ? captionSourceLanguage(bufferedAudioTrack()) : session.sourceLanguage;
        if (!supportsPlaybackVoice(language)) {
            return missingSpeechVoice(language);
        }
        return "";
    }

    private boolean supportsPlaybackVoice(String language) {
        return speech != null && (settings.automaticCaptionBuffer
                ? speech.supportsOffline(language) : speech.supports(language));
    }

    private String missingSpeechVoice(String language) {
        return language == null ? ui("player.no_speech_language")
                : ui("player.missing_voice", "language", languageName(language));
    }

    private boolean shouldWaitForCaptions() {
        return hasVideo && settings.automaticCaptionBuffer && settings.captionPrebufferSeconds != 0
                && (display != CueTimeline.Mode.OFF
                    || (read != CueTimeline.Mode.OFF && settings.dubbingVolume > 0));
    }

    private void requestPlayback() {
        boolean ended = player.getPlaybackState() == Player.STATE_ENDED;
        if (!shouldWaitForCaptions() || (player.getPlayWhenReady() && !ended)) {
            startBufferedPlayback();
            return;
        }
        wholeVideoBufferCancelled = false;
        beginCaptionPrebuffer();
        if (ended) seekForPlayback(player::seekToDefaultPosition);
        else sync();
    }

    private void startBufferedPlayback() {
        waitingForCaptionBuffer = false;
        player.play();
        sync();
    }

    private void beginCaptionPrebuffer() {
        waitingForCaptionBuffer = true;
        captionPrebufferProgress = -1;
        captionPrebufferProgressAt = android.os.SystemClock.elapsedRealtime();
        captionBufferIssue = null;
        renderCaptionBufferNotice(ui("player.buffer_waiting"), "player.buffer_waiting");
    }

    private void playAfterCaptionBufferIssue(String issue) {
        Toast.makeText(this, ui(issue), Toast.LENGTH_LONG).show();
        wholeVideoBufferCancelled = true;
        startBufferedPlayback();
    }

    private void cancelCaptionPrebuffer() {
        if (settings.captionPrebufferSeconds == CaptionBufferReadiness.WHOLE_VIDEO) {
            wholeVideoBufferCancelled = true;
            session.captionBuffer.prioritize();
            bufferedSpeech.stopPreparing();
        }
        pausePlayback();
    }

    private void pausePlayback() {
        waitingForCaptionBuffer = false;
        player.pause();
        sync();
    }

    private void seekForPlayback(Runnable seek) {
        boolean hold = player.getPlayWhenReady() && shouldWaitForCaptions();
        seekingPlayback = true;
        try {
            if (hold) {
                beginCaptionPrebuffer();
                player.pause();
            }
            seek.run();
        } finally {
            seekingPlayback = false;
        }
        sync();
    }

    private void sync() {
        if (destroyed || seekingPlayback) return;
        updatePlaybackLanguages();
        if (!hasVideo) {
            if (captionBufferNoticeRow != null) captionBufferNoticeRow.setVisibility(View.GONE);
            return;
        }
        long positionMs = player.getCurrentPosition();
        boolean buffering = settings.automaticCaptionBuffer && player.isPlaying();
        if (waitingForCaptionBuffer && !shouldWaitForCaptions()) {
            startBufferedPlayback();
            return;
        }
        if (waitingForCaptionBuffer && player.getDuration() > 0 && positionMs >= player.getDuration()) {
            waitingForCaptionBuffer = false;
        }
        long duration = player.getDuration();
        boolean wholeVideoSelected = settings.captionPrebufferSeconds == CaptionBufferReadiness.WHOLE_VIDEO;
        boolean wholeVideo = wholeVideoSelected && duration > 0 && !player.isCurrentMediaItemLive();
        boolean wholeVideoFallback = wholeVideoSelected && !wholeVideo;
        if (waitingForCaptionBuffer && duration <= 0 && player.getPlaybackState() != Player.STATE_READY) {
            if (android.os.SystemClock.elapsedRealtime() - captionPrebufferProgressAt
                    >= CaptionBufferReadiness.STALL_TIMEOUT_MS) {
                playAfterCaptionBufferIssue("player.buffer_asr_failed");
            }
            return;
        }
        if (wholeVideoFallback && player.getPlaybackState() == Player.STATE_READY) {
            long fallbackMs = waitingForCaptionBuffer
                    ? CaptionBufferReadiness.timedBufferMs(settings.captionPrebufferSeconds)
                    : CaptionBufferReadiness.playbackBufferMs(settings.captionPrebufferSeconds);
            long fallbackEnd = positionMs + fallbackMs;
            duration = player.isCurrentMediaItemLive() && duration > 0
                    ? Math.min(duration, fallbackEnd) : fallbackEnd;
        }
        boolean pausedPrebuffer = !wholeVideoBufferCancelled && started && !player.getPlayWhenReady() && shouldWaitForCaptions()
                && positionMs < duration && !wholeVideoFallback;
        boolean prebuffer = waitingForCaptionBuffer || pausedPrebuffer;
        long bufferStart = prebuffer && wholeVideo ? 0 : positionMs;
        long aheadMs = prebuffer && wholeVideo ? duration
                : CaptionBufferReadiness.timedBufferMs(settings.captionPrebufferSeconds);
        if (!prebuffer) aheadMs = CaptionBufferReadiness.playbackBufferMs(settings.captionPrebufferSeconds);
        long horizon = Math.min(duration, bufferStart + aheadMs);
        boolean speechEnabled = read != CueTimeline.Mode.OFF && settings.dubbingVolume > 0;
        boolean needsSource = display == CueTimeline.Mode.SOURCE || (speechEnabled && read == CueTimeline.Mode.SOURCE);
        boolean needsTranslation = display == CueTimeline.Mode.TRANSLATION
                || (speechEnabled && read == CueTimeline.Mode.TRANSLATION);
        CaptionBufferReadiness readiness = prebuffer
                ? captionBufferReadiness(bufferStart, horizon, needsTranslation, speechEnabled) : null;
        boolean ready = readiness != null && readiness.readyThrough >= horizon;
        VideoSession.AudioTrack selectedAudio = bufferedAudioTrack();
        if ((buffering || prebuffer) && !ready && session.sourceLanguage == null && selectedAudio != null
                && "auto".equals(captionSourceLanguage(selectedAudio)) && detector() != null) {
            String key = trackKey(selectedAudio);
            if (!languageProbe.failed(key) && (needsSource || needsTranslation)) {
                if (!languageProbe.running()) probe(selectedAudio, result -> {});
                captionPrebufferProgressAt = android.os.SystemClock.elapsedRealtime();
                renderCaptionBufferNotice(ui("lid.running"), "lid.running");
                return;
            }
        }
        if (ready && wholeVideo) session.captionBuffer.rememberCompleteTranscript();
        if (ready && waitingForCaptionBuffer) {
            startBufferedPlayback();
            return;
        }
        if (prebuffer && speechEnabled && bufferedSpeech.limitReached()) {
            session.captionBuffer.prioritize();
            bufferedSpeech.stopPreparing();
            captionBufferIssue = "player.buffer_speech_cache_limit";
            renderCaptionBufferNotice(ui(captionBufferIssue), captionBufferIssue);
            return;
        }
        if (waitingForCaptionBuffer) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (readiness != null && readiness.readyThrough > captionPrebufferProgress) {
                captionPrebufferProgress = readiness.readyThrough;
                captionPrebufferProgressAt = now;
            }
            String issue = captionPrebufferFailure(readiness, needsTranslation, speechEnabled,
                    now - captionPrebufferProgressAt >= CaptionBufferReadiness.STALL_TIMEOUT_MS);
            if (issue != null) {
                playAfterCaptionBufferIssue(issue);
                return;
            }
        }
        boolean preparing = buffering || (prebuffer && !ready);
        if (preparing && currentVideo != null && !currentVideo.equals(work.transcriptMutation())
                && (activeImprovement == null || !activeImprovement.running())) {
            VideoSession.AudioTrack track = bufferedAudioTrack();
            session.captionBuffer.update(bufferStart, duration, aheadMs, track == null ? -1 : track.index,
                    captionSourceLanguage(track),
                    settings.targetLanguage, needsSource, needsTranslation);
            if ((buffering || waitingForCaptionBuffer) && (needsSource || needsTranslation)
                    && "player.buffer_asr_missing".equals(session.captionBuffer.recognitionIssueAt(bufferStart))) {
                offerPlaybackVosk(false);
            }
        } else if (preparing || ready) {
            session.captionBuffer.prioritize();
            bufferedSpeech.stopPreparing();
        }
        TranscriptCue cue = session.timeline.at(positionMs);
        if (!prebuffer) updateCaptionBufferNotice(positionMs, horizon, cue, needsSource, needsTranslation,
                speechEnabled, wholeVideo);
        if (transcriptPanel.isShown()) {
            int current = cue == null ? -1 : session.cues.indexOf(cue);
            if (current != activeRow) {
                activeRow = current;
                cueAdapter.notifyDataSetChanged();
                if (follow && current >= 0) cueList.setSelection(current);
            }
        }
        boolean showOriginal = display == CueTimeline.Mode.SOURCE
                || (settings.automaticCaptionBuffer && display == CueTimeline.Mode.TRANSLATION
                    && cue != null && !cue.hasTranslation());
        String text = showOriginal && cue != null
                ? cue.sourceSubtitle(positionMs) : display.text(cue);
        if (!text.contentEquals(subtitle.getText())) subtitle.setText(text);
        subtitle.setVisibility(text.isEmpty() ? TextView.GONE : TextView.VISIBLE);

        boolean translatedSpeech = read == CueTimeline.Mode.TRANSLATION;
        if (settings.automaticCaptionBuffer) {
            if (speechEnabled && !session.hasTranscriptPreview()) {
                if (buffering) {
                    if (!bufferedSpeech.playWithFallback(bufferedLine(cue), positionMs,
                            settings.dubbingVolume / 100f, speech)) showStatus(ui("voice.unavailable"));
                } else {
                    speech.stop();
                    bufferedSpeech.stopPlayback();
                }
                if (preparing && bufferedSpeech.canPrepare(bufferStart, horizon, wholeVideoSelected)) {
                    for (int i = session.timeline.firstEndingAfter(bufferStart); i < session.cues.size(); i++) {
                        TranscriptCue next = session.cues.get(i);
                        if (next.startMs >= horizon) break;
                        if (next.startMs < bufferStart - BufferedCueSpeech.START_TOLERANCE_MS) continue;
                        BufferedCueSpeech.Line line = bufferedLine(next);
                        if (line != null && bufferedSpeech.prepare(line)) break;
                    }
                }
            } else {
                speech.stop();
                bufferedSpeech.stopPlayback();
            }
        } else if (session.hasTranscriptPreview() || read == CueTimeline.Mode.OFF || !player.isPlaying() || settings.dubbingVolume == 0
                || (translatedSpeech && (cue == null || !cue.hasTranslation()))) {
            speech.stop();
        } else {
            String language = read.speechLanguage(cue, session.sourceLanguage,
                    session.targetLanguage);
            speech.update(cue, read.text(cue), language, settings.dubbingVolume / 100f, effectiveVoice(language, translatedSpeech));
        }
        if (prebuffer) updateCaptionPrebufferNotice(bufferStart, horizon, readiness, needsTranslation,
                speechEnabled, wholeVideo, wholeVideoFallback);
    }

    private void updateCaptionBufferNotice(long position, long horizon, TranscriptCue cue,
                                           boolean needsSource, boolean needsTranslation,
                                           boolean speechEnabled, boolean wholeVideo) {
        captionBufferIssue = null;
        captionBufferVoiceIssue = false;
        String label = null;
        long duration = player.getDuration();
        if (settings.automaticCaptionBuffer && !session.busy && !session.hasTranscriptPreview()
                && position >= 0 && position < duration) {
            PlaybackCaptionBuffer buffer = session.captionBuffer;
            boolean paused = !player.getPlayWhenReady();
            if (cue != null && needsTranslation && !cue.hasTranslation()) {
                captionBufferTranslationIssue = true;
                captionBufferIssue = buffer.translationIssueFor(cue);
                if (buffer.translates(cue)) label = "player.buffer_translating";
                else if (paused) label = "player.buffer_resume";
            } else if (cue == null && (needsSource || needsTranslation) && !session.tracks.isEmpty()
                    && !buffer.recognizedAt(position)) {
                captionBufferTranslationIssue = false;
                captionBufferIssue = buffer.recognitionIssueAt(position);
                if (buffer.recognizesAt(position)) label = "player.buffer_recognizing";
                else if (paused) label = "player.buffer_resume";
            }
        }
        if (captionBufferIssue != null) label = captionBufferIssue;
        String message = label == null ? null : ui(label);
        if (settings.automaticCaptionBuffer && settings.captionPrebufferSeconds != 0
                && player.getPlayWhenReady() && (needsSource || needsTranslation)) {
            long start = wholeVideo ? 0 : position;
            long end = wholeVideo ? duration : horizon;
            // Speech for elapsed cues can be pruned as playback advances.
            CaptionBufferReadiness progress = captionBufferReadiness(start, end, needsTranslation,
                    speechEnabled, position);
            if (progress != null) {
                String progressLabel = wholeVideo ? "player.buffer_whole_video_buffered" : "player.buffer_playback";
                String progressText = wholeVideo
                        ? ui(progressLabel, "ready", SavedVideosDialog.formatPosition(progress.readyThrough),
                                "total", SavedVideosDialog.formatPosition(end))
                        : ui(progressLabel, "seconds", Long.toString(Math.max(0, progress.readyThrough - start) / 1000));
                if (wholeVideo && progress.readyThrough >= end) {
                    progressLabel = "player.buffer_whole_video_complete";
                    progressText = ui(progressLabel);
                }
                message = message == null ? progressText : progressText + "\n" + message;
                if (label == null) label = progressLabel;
            }
        }
        renderCaptionBufferNotice(message, label);
    }

    private String captionBufferTranscriptBlocker() {
        if (session.hasTranscriptPreview() || session.transcriptReview != null) {
            return "player.buffer_waiting_for_review";
        }
        return session.busy ? "player.buffer_waiting_for_transcript" : null;
    }

    private CaptionBufferReadiness captionBufferReadiness(long position, long horizon,
                                                           boolean needsTranslation, boolean speechEnabled) {
        return captionBufferReadiness(position, horizon, needsTranslation, speechEnabled, position);
    }

    private CaptionBufferReadiness captionBufferReadiness(long position, long horizon,
                                                           boolean needsTranslation, boolean speechEnabled,
                                                           long speechPosition) {
        if (horizon <= position || captionBufferTranscriptBlocker() != null) return null;
        return CaptionBufferReadiness.evaluate(position, horizon,
                session.captionBuffer.recognizedThrough(position, horizon), session.cues, session.timeline,
                needsTranslation, cue -> !speechEnabled || cue.startMs < speechPosition - BufferedCueSpeech.START_TOLERANCE_MS
                        || bufferedSpeech.hasPrepared(bufferedLine(cue)));
    }

    private String captionPrebufferFailure(CaptionBufferReadiness readiness, boolean needsTranslation,
                                           boolean speechEnabled, boolean stalled) {
        return CaptionBufferReadiness.failure(readiness, needsTranslation, speechEnabled, stalled,
                session.audioTrackScanFailed, session.captionBuffer::translationIssueFor,
                cue -> bufferedSpeech.issueFor(bufferedLine(cue)), session.captionBuffer::recognitionIssueAt);
    }
    private void updateCaptionPrebufferNotice(long position, long horizon, CaptionBufferReadiness readiness,
                                              boolean needsTranslation, boolean speechEnabled, boolean wholeVideo,
                                              boolean wholeVideoFallback) {
        captionBufferIssue = null;
        captionBufferTranslationIssue = false;
        captionBufferVoiceIssue = false;
        String milestone = captionBufferTranscriptBlocker();
        if (milestone == null) milestone = "player.buffer_waiting";
        String progress = ui(milestone);
        if (readiness != null) {
            long totalSeconds = (horizon - position + 999) / 1_000;
            if (readiness.readyThrough >= horizon) {
                renderCaptionBufferNotice(ui("player.buffer_prepared", "seconds", String.valueOf(totalSeconds)),
                        "player.buffer_prepared");
                return;
            }
            PlaybackCaptionBuffer buffer = session.captionBuffer;
            long readySeconds = (readiness.readyThrough - position) / 1_000;
            progress = wholeVideo
                    ? ui("player.buffer_whole_video_progress", "ready",
                            SavedVideosDialog.formatPosition(readiness.readyThrough), "total",
                            SavedVideosDialog.formatPosition(horizon))
                    : ui("player.buffer_progress", "ready", String.valueOf(readySeconds),
                            "total", String.valueOf(totalSeconds));
            TranscriptCue blocked = readiness.blockingCue;
            if (blocked == null) {
                captionBufferIssue = buffer.recognitionIssueAt(readiness.readyThrough);
                if (captionBufferIssue == null && session.audioTrackScanFailed) {
                    captionBufferIssue = "player.buffer_audio_unavailable";
                }
            } else if (needsTranslation && !blocked.hasTranslation()) {
                captionBufferIssue = buffer.translationIssueFor(blocked);
                captionBufferTranslationIssue = true;
            } else if (speechEnabled) {
                BufferedCueSpeech.Line line = bufferedLine(blocked);
                captionBufferIssue = line == null
                        ? "player.buffer_source_required" : bufferedSpeech.issueFor(line);
                captionBufferVoiceIssue = "player.buffer_voice_missing".equals(captionBufferIssue);
            }
        }
        if (captionBufferIssue != null) {
            progress += "\n" + ui(captionBufferIssue);
            milestone = captionBufferIssue;
        }
        if (wholeVideoFallback) progress += "\n" + ui("player.buffer_whole_video_fallback");
        renderCaptionBufferNotice(progress, milestone);
    }

    private void renderCaptionBufferNotice(String text, String milestone) {
        boolean announce = milestone != null && (captionBufferNoticeRow.getVisibility() != View.VISIBLE
                || !milestone.equals(captionBufferNoticeMilestone));
        captionBufferNoticeMilestone = milestone;
        if (announce || text == null || !text.contentEquals(captionBufferNotice.getText())) {
            captionBufferNotice.setAccessibilityLiveRegion(announce
                    ? View.ACCESSIBILITY_LIVE_REGION_POLITE : View.ACCESSIBILITY_LIVE_REGION_NONE);
        }
        captionBufferNoticeRow.setVisibility(text == null ? View.GONE : View.VISIBLE);
        if (text == null) return;
        if (!text.contentEquals(captionBufferNotice.getText())) captionBufferNotice.setText(text);
        playWithoutCaptionBuffer.setVisibility(waitingForCaptionBuffer ? View.VISIBLE : View.GONE);
        cancelCaptionBufferWait.setVisibility(waitingForCaptionBuffer ? View.VISIBLE : View.GONE);
        boolean actionable = captionBufferIssue != null
                && !"player.buffer_audio_unavailable".equals(captionBufferIssue)
                && !"player.buffer_speech_cache_limit".equals(captionBufferIssue)
                && !"models.requires_arm64".equals(captionBufferIssue)
                && !"models.m2m_pair_unsupported".equals(captionBufferIssue);
        captionBufferAction.setVisibility(actionable ? View.VISIBLE : View.GONE);
        if (actionable) {
            String action = ui("player.buffer_asr_missing".equals(captionBufferIssue) ? "models.recognition_download"
                    : "player.buffer_translation_missing".equals(captionBufferIssue) ? "models.fetch_missing"
                    : isCaptionModelIssue() ? "models.manage"
                    : "player.buffer_source_required".equals(captionBufferIssue) ? "settings.language" : "common.retry");
            if (!action.contentEquals(captionBufferAction.getText())) captionBufferAction.setText(action);
        }
    }

    private boolean isCaptionModelIssue() {
        return "player.buffer_asr_missing".equals(captionBufferIssue)
                || "player.buffer_translation_missing".equals(captionBufferIssue) || captionBufferVoiceIssue;
    }

    private String offeredRecognition;

    private void offerPlaybackVosk(boolean explicit) {
        VideoSession.AudioTrack track = bufferedAudioTrack();
        if (track == null || !started || session.busy || settingsScreen != null || (!explicit && !hasWindowFocus())) return;
        String language = session.sourceLanguage == null ? captionSourceLanguage(track) : session.sourceLanguage;
        if (VoskModelStore.downloadKey(language) == null) {
            if (explicit) showModels(ModelTab.RECOGNITION, null);
            return;
        }
        String id = openRequest + "/" + track.index + "/" + language;
        if (!explicit && id.equals(offeredRecognition)) return;
        offeredRecognition = id;
        int request = openRequest;
        requestVosk(language, () -> request == openRequest && hasVideo && bufferedAudioTrack() == track
                && language.equals(session.sourceLanguage == null ? captionSourceLanguage(track) : session.sourceLanguage),
                installed -> {
                    session.captionBuffer.retry();
                    sync();
                });
    }

    private void handleCaptionBufferIssue() {
        if ("player.buffer_asr_missing".equals(captionBufferIssue)) {
            offerPlaybackVosk(true);
        } else if ("player.buffer_translation_missing".equals(captionBufferIssue)) {
            String source = session.sourceLanguage == null ? settings.sourceLanguage : session.sourceLanguage;
            String target = session.targetLanguage == null ? settings.targetLanguage : session.targetLanguage;
            M2mModelStore model = PlaybackCaptionBuffer.playbackM2mModel(work.models, source, target);
            if (work.models.readyForTranslation(model)) session.captionBuffer.retry();
            else showTranslationModelSetup(model);
        } else if (isCaptionModelIssue()) {
            ModelTab tab = captionBufferVoiceIssue ? ModelTab.VOICE
                    : captionBufferTranslationIssue ? ModelTab.TRANSLATION : ModelTab.RECOGNITION;
            showModels(tab, null);
        } else if ("player.buffer_source_required".equals(captionBufferIssue)) {
            showLanguageSettings();
        } else if (captionBufferIssue != null) {
            session.captionBuffer.retry();
            bufferedSpeech.retry();
            sync();
        }
    }

    private VideoSession.AudioTrack bufferedAudioTrack() {
        if (session.tracks.isEmpty()) return null;
        return session.tracks.get(Math.max(0, playingTrack(session.tracks)));
    }

    private String captionSourceLanguage(VideoSession.AudioTrack track) {
        if (track != null && "auto".equals(settings.sourceLanguage)) {
            String cached = detectedLanguage(trackKey(track));
            if (cached != null) return cached;
            if (detector() != null) return "auto";
        }
        return captionSourceLanguage(track == null ? null : track.language);
    }

    String captionSourceLanguage(String languageTag) {
        if (!"auto".equals(settings.sourceLanguage) || languageTag == null) return settings.sourceLanguage;
        return captionSourceLanguageTag(languageTag);
    }

    private String captionSourceLanguageTag(String languageTag) {
        String trackLanguage = audioLanguage(languageTag);
        for (String language : recognitionLanguages()) {
            if (trackLanguage.equals(audioLanguage(language))) return language;
        }
        return "auto";
    }

    private BufferedCueSpeech.Line bufferedLine(TranscriptCue cue) {
        String text = read.text(cue);
        if (TextChecks.isBlank(text)) return null;
        String source = session.sourceLanguage == null
                ? captionSourceLanguage(bufferedAudioTrack()) : session.sourceLanguage;
        String language = read.speechLanguage(cue, source,
                session.targetLanguage == null ? settings.targetLanguage : session.targetLanguage);
        if (TextChecks.isBlank(text) || language == null || "auto".equals(language)) return null;
        return new BufferedCueSpeech.Line(cue, text, language,
                effectiveVoice(language, read == CueTimeline.Mode.TRANSLATION), AppSettings.voicePreference(this));
    }

    boolean canStartBufferedSpeech(TranscriptCue cue) {
        long position = player.getCurrentPosition();
        return hasVideo && settings.automaticCaptionBuffer && player.isPlaying()
                && read != CueTimeline.Mode.OFF && settings.dubbingVolume > 0
                && session.timeline.at(position) == cue;
    }

    boolean canInstallAppUpdate() {
        return !player.getPlayWhenReady() && !session.busy && session.runningTask == null
                && !storageWorkBusy && !modelSessionBusy && !videoDownloads.isDownloading()
                && (activeImprovement == null || !activeImprovement.running());
    }

    @Override
    protected void onResume() {
        super.onResume();
        appUpdates.resume();
        refreshVisibleStorage();
        if (modelForm != null && modelTab == ModelTab.VOICE) renderModels();
    }

    @Override
    protected void onPause() {
        appUpdates.pause();
        if (telegramContent != null) {
            telegramContent.saveReadingPosition();
            telegramContent.stopPostSpeech();
        }
        if (sentenceSplitDialog != null) sentenceSplitDialog.dismiss();
        if (modelVoicePreview != null) modelVoicePreview.stop();
        super.onPause();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (destroyed) return;
        boolean hidden = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN;
        if (telegramContent != null && (hidden || isSystemMemoryLow())) telegramContent.trimMemory();
        if (hidden && session != null) {
            session.captionBuffer.releaseIdleTranslation();
            session.captionBuffer.releaseIdleRecognition();
        }
    }

    boolean isSystemMemoryLow() {
        android.app.ActivityManager manager = getSystemService(android.app.ActivityManager.class);
        if (manager == null) return false;
        android.app.ActivityManager.MemoryInfo info = new android.app.ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        return info.lowMemory;
    }

    private final Runnable releaseIdleRecognition = () -> {
        if (!started && !destroyed) session.captionBuffer.releaseIdleRecognition();
    };

    @Override
    protected void onStart() {
        super.onStart();
        main.removeCallbacks(releaseIdleRecognition);
        started = true;
        showWhisperImportResult();
        if (webVideoCaptions != null) webVideoCaptions.setForeground(true);
        if (hasVideo) updateControls(work.status());
        else updateHomeTask();
        showTranscriptReview();
        PlaybackException error = player.getPlayerError();
        if (hasVideo && error != null && error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED) {
            recoverReclaimedDecoder(error);
        }
        main.post(tick);
    }

    @Override
    protected void onStop() {
        if (onlineVideoExport != null) onlineVideoExport.stopRendering();
        if (transcriptReviewDialog != null) transcriptReviewDialog.dismiss();
        if (webVideoCaptions != null) webVideoCaptions.setForeground(false);
        if (videoDownloads != null) videoDownloads.closeWebSearch();
        if (telegramContent != null) telegramContent.stopInlinePlayback();
        started = false;
        cancelDecoderRetry();
        main.removeCallbacks(tick);
        main.removeCallbacks(taskClock);
        taskClockScheduled = false;
        main.removeCallbacks(hideControls);
        waitingForCaptionBuffer = false;
        player.pause();
        speech.stop();
        bufferedSpeech.reset();
        session.captionBuffer.prioritize();
        if (!isChangingConfigurations()) main.postDelayed(releaseIdleRecognition, 30_000L);
        if (audioPreview != null) audioPreview.stop();
        savePlaybackSession();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (undoPopup != null) undoPopup.dismiss();
        languageProbe.reset();
        main.removeCallbacks(releaseIdleRecognition);
        if (webVideoCaptions != null) webVideoCaptions.close();
        if (webVideoPlayer != null) webVideoPlayer.dismiss();
        if (onlineVideoExport != null) onlineVideoExport.close();
        appUpdates.close();
        destroyed = true;
        if (taskPage != null) taskPage.dismiss();
        if (improvementList != null) improvementList.dialog.dismiss();
        if (inlineImprovementDialog != null) inlineImprovementDialog.dismiss();
        main.removeCallbacks(improvementClock);
        if (activeImprovement != null && activeImprovement.running()) finishImprovement(activeImprovement, true);
        if (telegramContent != null) telegramContent.close();
        clearAudioSettings();
        cancelDecoderRetry();
        main.removeCallbacks(hideStatus);
        main.removeCallbacks(hideControls);
        player.release();
        work.detachModels(modelObserver);
        work.detach(workObserver);
        sessionStore.close();
        storageIo.shutdownNow();
        improvementScanWorker.shutdownNow();
        boolean retainTelegram = videoDownloads.detach(telegramSession);
        savedVideosDialog.close();
        home.close();
        speech.close();
        bufferedSpeech.close();
        if (telegramSession instanceof TdJsonTelegramSessionClient) {
            TdJsonTelegramSessionClient client = (TdJsonTelegramSessionClient) telegramSession;
            if (!retainTelegram) client.closeTransport();
        }
        super.onDestroy();
    }

    int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
