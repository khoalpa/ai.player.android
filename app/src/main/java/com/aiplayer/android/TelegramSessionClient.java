package com.aiplayer.android;

/**
 * Boundary between the Android UI and a separately reviewed official TDLib native client.
 *
 * Every operation is user-initiated. Never persist verification codes, passwords, or
 * app credentials in logs, SharedPreferences, repository files, or analytics.
 */
interface TelegramSessionClient {
    String SAVE_RESTRICTED = UiText.label("telegram.save_export_restricted");
    String SAVE_PERMISSION_UNVERIFIED = UiText.label("telegram.save_permission_unverified");

    static boolean isSavePermissionError(String error) {
        return SAVE_RESTRICTED.equals(error) || SAVE_PERMISSION_UNVERIFIED.equals(error);
    }

    interface Completion { void finished(String error); }
    interface MessageVideoResult {
        void finished(String localFilePath, String error);
        default boolean isCancelled() { return false; }
        default void progress(long bytes, long total) {}
    }
    interface VideoStream extends AutoCloseable {
        androidx.media3.datasource.DataSource.Factory dataSourceFactory();
        @Override void close();
    }
    interface VideoStreamResult extends MessageVideoResult {
        void opened(VideoStream stream);
    }
    default void openMessageVideoStreamForExport(String postUrl, VideoStreamResult callback) {
        callback.finished(null, SAVE_PERMISSION_UNVERIFIED);
    }
    default void openMessageVideoStream(String postUrl, VideoStreamResult callback) {
        callback.finished(null, UiText.label("telegram.viewer_failed"));
    }
    interface Listener { void authorizationChanged(TelegramAuthorizationFlow.State state); }

    boolean isNativeAvailable();
    TelegramAuthorizationFlow.State authorizationState();
    void start(Listener listener, Completion callback);
    void submitPhone(String internationalPhone, Completion callback);
    void submitCode(char[] verificationCode, Completion callback);
    void submitTwoStepPassword(char[] password, Completion callback);
    void downloadMessageVideo(String publicChannel, long messageId, MessageVideoResult callback);
    default void prepareMessageVideoForPlayback(String postUrl, MessageVideoResult callback) {
        callback.finished(null, "Bản dựng này chưa hỗ trợ phát video qua TDLib.");
    }
    default void downloadPrivateMessageVideo(String postUrl, MessageVideoResult callback) {
        callback.finished(null, "Bản dựng này chưa hỗ trợ liên kết Telegram riêng tư.");
    }
    default void cancelMessageVideo(MessageVideoResult callback) {}
    void logoutAndClearSession(Completion callback);
}
