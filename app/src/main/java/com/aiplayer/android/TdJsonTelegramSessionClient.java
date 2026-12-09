package com.aiplayer.android;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.Build;
import org.drinkless.tdlib.JsonClient;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * TDLib JSONJava transport. Requires matching official libtdjsonjava.so at runtime.
 * Only messages explicitly requested by the user are downloaded.
 */
final class TdJsonTelegramSessionClient implements TelegramSessionClient {
    private static final String TAG = "TdJsonSession";
    private static final long LIMIT_BYTES = VideoUrlPolicy.MAX_BYTES;
    private static final Map<Integer, TdJsonTelegramSessionClient> CLIENTS = new ConcurrentHashMap<>();
    private static Thread receiver;
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TelegramAuthorizationFlow flow = new TelegramAuthorizationFlow();
    private final Map<String, java.util.function.Consumer<JSONObject>> pending = new ConcurrentHashMap<>();
    private final Map<Integer, MessageVideoResult> downloads = new ConcurrentHashMap<>();
    private final AtomicLong requestIds = new AtomicLong();
    private final int apiId;
    private final String apiHash;
    private volatile boolean nativeLoaded;
    private volatile boolean running;
    private volatile int clientId;
    private volatile Listener stateListener;
    private volatile Completion logoutCompletion;

    TdJsonTelegramSessionClient(Context context, int apiId, String apiHash) {
        this.context = context.getApplicationContext();
        this.apiId = apiId;
        this.apiHash = apiHash == null ? "" : apiHash.trim();
        try {
            // This fails closed until an audited matching JSONJava binary is bundled.
            System.loadLibrary("tdjsonjava");
            nativeLoaded = true;
        } catch (UnsatisfiedLinkError unavailable) {
            flow.onNativeLibraryUnavailable();
        }
    }

    void detachListener() { stateListener = null; }

    synchronized void closeTransport() {
        stateListener = null;
        running = false;
        int closing = clientId;
        clientId = 0;
        CLIENTS.remove(closing, this);
        main.removeCallbacksAndMessages(null);
        pending.clear();
        downloads.clear();
        logoutCompletion = null;
        if (nativeLoaded && closing != 0) {
            try {
                JsonClient.send(closing, request("close").toString());
            } catch (LinkageError ignored) {
                // Native bridge may already have been unloaded.
            }
        }
    }

    @Override public boolean isNativeAvailable() { return nativeLoaded; }
    @Override public TelegramAuthorizationFlow.State authorizationState() { return flow.state(); }

    @Override public synchronized void start(Listener listener, Completion callback) {
        if (!nativeLoaded) {
            callback.finished(UiText.label("telegram.native_missing"));
            return;
        }
        if (apiId <= 0 || apiHash.isEmpty()) {
            callback.finished(UiText.label("telegram.api_missing"));
            return;
        }
        stateListener = listener;
        if (running) {
            listener.authorizationChanged(flow.state());
            callback.finished(null);
            return;
        }
        try {
            clientId = JsonClient.createClientId();
            running = true;
            registerReceiver(clientId, this);
            // Trigger the initial update. Only updateAuthorizationState advances the flow.
            send(request("getAuthorizationState"), response -> {
                if ("error".equals(response.optString("@type"))) {
                    flow.onError();
                    if (stateListener != null) stateListener.authorizationChanged(flow.state());
                }
            });
            callback.finished(null);
        } catch (LinkageError error) {
            nativeLoaded = false;
            flow.onNativeLibraryUnavailable();
            callback.finished(UiText.label("telegram.binding_mismatch"));
        }
    }

    private static synchronized void registerReceiver(int id, TdJsonTelegramSessionClient client) {
        CLIENTS.put(id, client);
        if (receiver != null) return;
        // TDLib exposes one receive queue for all client IDs.
        receiver = new Thread(TdJsonTelegramSessionClient::poll, "AIPlayer-TDLib");
        receiver.setDaemon(true);
        receiver.start();
    }

    private static void poll() {
        try {
            while (true) {
                String data = JsonClient.receive(0.5);
                if (data == null) continue;
                try {
                    JSONObject object = new JSONObject(data);
                    int id = object.optInt("@client_id");
                    TdJsonTelegramSessionClient client = CLIENTS.get(id);
                    if (client != null) client.handleIncoming(id, object);
                } catch (org.json.JSONException malformed) {
                    android.util.Log.w(TAG, "Invalid TDLib response");
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            Map<Integer, TdJsonTelegramSessionClient> disconnected;
            synchronized (TdJsonTelegramSessionClient.class) {
                disconnected = new java.util.HashMap<>(CLIENTS);
                CLIENTS.clear();
                receiver = null;
            }
            disconnected.forEach((id, client) -> client.transportFailed(id));
        }
    }

    private synchronized void handleIncoming(int id, JSONObject object) {
        if (!running || id != clientId) return;
        try {
            switch (object.optString("@type")) {
                case "updateAuthorizationState":
                    JSONObject state = object.optJSONObject("authorization_state");
                    handleAuthorizationState(state == null ? null : state.optString("@type", null));
                    break;
                case "updateFile":
                    onFile(object.optJSONObject("file"));
                    break;
                default:
                    var handler = pending.remove(object.optString("@extra"));
                    if (handler != null) main.post(() -> {
                        if (clientId == id) handler.accept(object);
                    });
            }
        } catch (RuntimeException | LinkageError failure) {
            transportFailed(id);
        }
    }

    private synchronized void transportFailed(int id) {
        if (id != clientId || !running) return;
        CLIENTS.remove(id, this);
        running = false;
        pending.clear();
        downloads.clear();
        flow.onError();
        main.post(() -> {
            if (clientId != id) return;
            Listener listener = stateListener;
            if (listener != null) listener.authorizationChanged(flow.state());
            finishLogout(UiText.label("telegram.session_closed"));
        });
    }

    private void handleAuthorizationState(String kind) {
        int id = clientId;
        flow.onTdlibAuthorizationState(kind);
        if ("authorizationStateWaitTdlibParameters".equals(kind)) configureTdlib();
        if ("authorizationStateClosed".equals(kind)) {
            CLIENTS.remove(id, this);
            running = false;
            pending.clear();
            downloads.clear();
            main.post(() -> {
                if (clientId == id) finishLogout(null);
            });
        }
        main.post(() -> {
            Listener listener = stateListener;
            if (clientId == id && listener != null) listener.authorizationChanged(flow.state());
        });
    }

    private void configureTdlib() {
        try {
            File database = new File(context.getNoBackupFilesDir(), "tdlib/db");
            File media = new File(context.getNoBackupFilesDir(), "tdlib/files");
            if ((!database.isDirectory() && !database.mkdirs())
                    || (!media.isDirectory() && !media.mkdirs()))
                throw new IllegalStateException("Không tạo được thư mục dữ liệu TDLib");
            JSONObject params = request("setTdlibParameters");
            params.put("database_directory", database.getAbsolutePath());
            params.put("files_directory", media.getAbsolutePath());
            params.put("use_file_database", true);
            params.put("use_chat_info_database", true);
            params.put("use_message_database", true);
            params.put("use_secret_chats", false);
            params.put("api_id", apiId);
            params.put("api_hash", apiHash);
            params.put("system_language_code", "vi");
            params.put("device_model", Build.MODEL);
            params.put("system_version", Build.VERSION.RELEASE);
            params.put("application_version", "AI Player 0.1");
            String key = TelegramDatabaseKey.load(database.getParentFile());
            params.put("database_encryption_key", key);
            send(params, response -> {
                if (response.optInt("code") == 401
                        && "Wrong database encryption key".equals(response.optString("message"))) {
                    migrateLegacyDatabase(params, key);
                } else if (!"ok".equals(response.optString("@type"))) {
                    databaseConfigurationFailed(response);
                }
            });
        } catch (Exception error) {
            flow.onError();
            Listener listener = stateListener;
            if (listener != null) main.post(() -> listener.authorizationChanged(flow.state()));
        }
    }

    private void migrateLegacyDatabase(JSONObject params, String key) {
        try {
            params.put("database_encryption_key", "");
            send(params, response -> {
                if (!"ok".equals(response.optString("@type"))) {
                    databaseConfigurationFailed(response);
                    return;
                }
                try {
                    send(request("setDatabaseEncryptionKey").put("new_encryption_key", key), changed -> {
                        if (!"ok".equals(changed.optString("@type"))) {
                            android.util.Log.w(TAG, "TDLib database key migration failed");
                        }
                    });
                } catch (org.json.JSONException error) {
                    android.util.Log.w(TAG, "TDLib database key migration request failed");
                }
            });
        } catch (org.json.JSONException error) {
            databaseConfigurationFailed(new JSONObject());
        }
    }

    private void databaseConfigurationFailed(JSONObject response) {
        android.util.Log.w(TAG, "setTdlibParameters failed, code=" + response.optInt("code", -1));
        flow.onError();
        Listener listener = stateListener;
        if (listener != null) listener.authorizationChanged(flow.state());
    }

    private JSONObject request(String name) {
        try {
            return new JSONObject().put("@type", name);
        } catch (org.json.JSONException error) {
            throw new IllegalStateException("Cannot create TDLib request", error);
        }
    }

    private void send(JSONObject data, java.util.function.Consumer<JSONObject> handler) {
        send(Long.toString(requestIds.incrementAndGet()), data, handler);
    }

    private void send(String key, JSONObject data, java.util.function.Consumer<JSONObject> handler) {
        try {
            data.put("@extra", key);
            pending.put(key, handler);
            JsonClient.send(clientId, data.toString());
        } catch (Exception | LinkageError error) {
            pending.remove(key);
            main.post(() -> handler.accept(new JSONObject()));
        }
    }

    private long readingAccountId;

    static final class AccountProfile {
        final String name;
        final String username;

        AccountProfile(String name, String username) {
            this.name = name;
            this.username = username;
        }
    }

    void accountProfile(java.util.function.Consumer<AccountProfile> callback) {
        send(request("getMe"), response -> {
            if (!"user".equals(response.optString("@type"))) {
                callback.accept(null);
                return;
            }
            readingAccountId = response.optLong("id");
            String name = (response.optString("first_name") + " " + response.optString("last_name")).trim();
            callback.accept(new AccountProfile(name, activeUsername(response)));
        });
    }

    private static String activeUsername(JSONObject account) {
        JSONObject usernames = account.optJSONObject("usernames");
        JSONArray active = usernames == null ? null : usernames.optJSONArray("active_usernames");
        String username = active == null ? "" : active.optString(0);
        return username.isEmpty() ? account.optString("username") : username;
    }

    void readingAccount(java.util.function.LongConsumer callback) {
        if (readingAccountId != 0) {
            callback.accept(readingAccountId);
            return;
        }
        send(request("getMe"), response -> {
            if ("user".equals(response.optString("@type"))) readingAccountId = response.optLong("id");
            callback.accept(readingAccountId);
        });
    }

    private void authRequest(JSONObject request, Completion callback) {
        send(request, response -> {
            if ("error".equals(response.optString("@type")))
                callback.finished(messageError(response, UiText.label("telegram.request_rejected")));
            else if (!"ok".equals(response.optString("@type")))
                callback.finished(UiText.label("telegram.no_confirmation"));
            else callback.finished(null);
        });
    }

    private boolean canSubmit(TelegramAuthorizationFlow.State state, Completion callback) {
        if (!nativeLoaded || !running || flow.state() != state) {
            callback.finished(UiText.label("telegram.auth_state_invalid"));
            return false;
        }
        return true;
    }

    @Override public void submitPhone(String phone, Completion callback) {
        if (!canSubmit(TelegramAuthorizationFlow.State.PHONE_REQUIRED, callback)) return;
        try {
            JSONObject request = request("setAuthenticationPhoneNumber");
            request.put("phone_number", phone);
            authRequest(request, callback);
        } catch (Exception error) { callback.finished(UiText.label("telegram.phone_invalid")); }
    }

    @Override public void submitCode(char[] verificationCode, Completion callback) {
        if (!canSubmit(TelegramAuthorizationFlow.State.CODE_REQUIRED, callback)) {
            if (verificationCode != null) java.util.Arrays.fill(verificationCode, '\0');
            return;
        }
        try {
            JSONObject request = request("checkAuthenticationCode");
            request.put("code", new String(verificationCode));
            authRequest(request, callback);
        } catch (Exception error) { callback.finished(UiText.label("telegram.code_invalid")); }
        finally { if (verificationCode != null) java.util.Arrays.fill(verificationCode, '\0'); }
    }

    @Override public void submitTwoStepPassword(char[] password, Completion callback) {
        if (!canSubmit(TelegramAuthorizationFlow.State.PASSWORD_REQUIRED, callback)) {
            if (password != null) java.util.Arrays.fill(password, '\0');
            return;
        }
        try {
            JSONObject request = request("checkAuthenticationPassword");
            request.put("password", new String(password));
            authRequest(request, callback);
        } catch (Exception error) { callback.finished(UiText.label("telegram.password_invalid")); }
        finally { if (password != null) java.util.Arrays.fill(password, '\0'); }
    }

    @Override public void downloadMessageVideo(String publicChannel, long messageId,
                                                MessageVideoResult callback) {
        if (!nativeLoaded || !running || flow.state() != TelegramAuthorizationFlow.State.READY) {
            callback.finished(null, UiText.label("telegram.sign_in_required"));
            return;
        }
        try {
            JSONObject search = request("searchPublicChat");
            search.put("username", publicChannel);
            send(search, chat -> {
                if (!"chat".equals(chat.optString("@type"))) {
                    callback.finished(null, messageError(chat, UiText.label("telegram.channel_not_found")));
                    return;
                }
                try {
                    long tdlibMessageId = TelegramMessageReference.toTdlibMessageId(messageId);
                    JSONObject get = request("getMessage");
                    get.put("chat_id", chat.getLong("id"));
                    get.put("message_id", tdlibMessageId);
                    send(get, message -> onMessage(message, callback));
                } catch (Exception error) {
                    callback.finished(null, UiText.label("telegram.post_id_unreadable"));
                }
            });
        } catch (Exception error) { callback.finished(null, UiText.label("telegram.invalid_link")); }
    }

    @Override public void downloadPrivateMessageVideo(String postUrl, MessageVideoResult callback) {
        resolveMessageVideo(postUrl, callback, false, false);
    }

    @Override public void openMessageVideoStream(String postUrl, VideoStreamResult callback) {
        prepareMessageVideoForPlayback(postUrl, callback);
    }

    @Override public void prepareMessageVideoForPlayback(String postUrl, MessageVideoResult callback) {
        try {
            TelegramLink link = TelegramLink.parse(postUrl);
            if (link.isComment() || (!link.isPublicPost() && !link.isPrivatePost())) {
                callback.finished(null, UiText.label("telegram.tdlib_link_unsupported"));
                return;
            }
            resolveMessageVideo(link.url.toString(), callback, true, false);
        } catch (Exception error) {
            callback.finished(null, UiText.label("telegram.invalid_link"));
        }
    }

    @Override public void openMessageVideoStreamForExport(String postUrl, VideoStreamResult callback) {
        resolveMessageVideo(postUrl, callback, true, true);
    }

    private void resolveMessageVideo(String postUrl, MessageVideoResult callback, boolean playback,
                                     boolean exporting) {
        if (!nativeLoaded || !running || flow.state() != TelegramAuthorizationFlow.State.READY) {
            callback.finished(null, UiText.label("telegram.sign_in_required"));
            return;
        }
        try {
            JSONObject get = request("getMessageLinkInfo");
            get.put("url", postUrl);
            send(get, info -> {
                if (callback.isCancelled()) return;
                JSONObject message = "messageLinkInfo".equals(info.optString("@type"))
                        ? info.optJSONObject("message") : null;
                if (message == null) {
                    callback.finished(null, UiText.label("telegram.post_access_failed"));
                    return;
                }
                if (playback && "message".equals(message.optString("@type"))) {
                    if (exporting) {
                        checkMessageSavePermission(message, allowed -> {
                            if (callback.isCancelled()) return;
                            if (allowed) downloadVideoFile(message, callback, true);
                            else callback.finished(null, SAVE_RESTRICTED);
                        });
                    } else {
                        downloadVideoFile(message, callback, true);
                    }
                } else if (playback) {
                    callback.finished(null, UiText.label("telegram.video_access_failed"));
                } else {
                    onMessage(message, callback);
                }
            });
        } catch (Exception error) {
            callback.finished(null, UiText.label("telegram.invalid_link"));
        }
    }

    void checkSavePermission(TelegramLink link, java.util.function.Consumer<Boolean> callback) {
        if (!running || flow.state() != TelegramAuthorizationFlow.State.READY) {
            callback.accept(false);
            return;
        }
        try {
            send(request("getMessageLinkInfo").put("url", link.url.toString()), info -> {
                JSONObject message = info.optJSONObject("message");
                checkMessageSavePermission(message, callback);
            });
        } catch (org.json.JSONException error) {
            callback.accept(false);
        }
    }

    private void checkMessageSavePermission(JSONObject message, java.util.function.Consumer<Boolean> callback) {
        if (message == null || message.has("can_be_saved")) {
            callback.accept(message != null && message.optBoolean("can_be_saved"));
            return;
        }
        try {
            send(request("getMessageProperties").put("chat_id", message.getLong("chat_id"))
                    .put("message_id", message.getLong("id")), properties ->
                    callback.accept("messageProperties".equals(properties.optString("@type"))
                            && properties.optBoolean("can_be_saved")));
        } catch (org.json.JSONException error) {
            callback.accept(false);
        }
    }

    private final java.util.Set<String> pendingInvites = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static final class PublicChat {
        final String title;
        final String username;
        final boolean channel;

        PublicChat(String title, String username, boolean channel) {
            this.title = title;
            this.username = username;
            this.channel = channel;
        }
    }

    void searchPublicGroups(String query,
                            java.util.function.BiConsumer<java.util.List<PublicChat>, Boolean> callback) {
        inviteRequest(request("searchPublicChats"), "query", query, result -> {
            JSONArray ids = result.optJSONArray("chat_ids");
            if (ids == null) {
                callback.accept(java.util.Collections.emptyList(), true);
                return;
            }
            int count = Math.min(ids.length(), 30);
            if (count == 0) {
                callback.accept(java.util.Collections.emptyList(), false);
                return;
            }
            PublicChat[] matches = new PublicChat[count];
            int[] remaining = {count};
            boolean[] incomplete = {false};
            for (int index = 0; index < count; index++) {
                int slot = index;
                loadPublicGroup(ids.optLong(index), (match, failed) -> {
                    matches[slot] = match;
                    incomplete[0] |= failed;
                    if (--remaining[0] != 0) return;
                    java.util.List<PublicChat> groups = new java.util.ArrayList<>();
                    for (PublicChat entry : matches) {
                        if (entry != null) groups.add(entry);
                    }
                    callback.accept(groups, incomplete[0]);
                });
            }
        });
    }

    private void loadPublicGroup(long id, java.util.function.BiConsumer<PublicChat, Boolean> callback) {
        inviteRequest(request("getChat"), "chat_id", id, chat -> {
            JSONObject type = chat.optJSONObject("type");
            if (type == null || !"chat".equals(chat.optString("@type"))) {
                callback.accept(null, true);
                return;
            }
            if (!"chatTypeSupergroup".equals(type.optString("@type"))) {
                callback.accept(null, false);
                return;
            }
            inviteRequest(request("getSupergroup"), "supergroup_id", type.optLong("supergroup_id"), group -> {
                if (!"supergroup".equals(group.optString("@type"))) {
                    callback.accept(null, true);
                    return;
                }
                String username = activeUsername(group);
                callback.accept(username.isEmpty() ? null
                        : new PublicChat(chat.optString("title"), username, type.optBoolean("is_channel")), false);
            });
        });
    }

    void checkInvite(String link, java.util.function.Consumer<JSONObject> callback) {
        inviteRequest(request("checkChatInviteLink"), "invite_link", link, callback);
    }

    boolean isInvitePending(String link) {
        return pendingInvites.contains(link);
    }

    void joinInvite(String link, java.util.function.Consumer<JSONObject> callback) {
        inviteRequest(request("joinChatByInviteLink"), "invite_link", link, result -> {
            if ("INVITE_REQUEST_SENT".equals(result.optString("message"))) pendingInvites.add(link);
            callback.accept(result);
        });
    }

    void checkInviteMembership(long chatId, java.util.function.Consumer<Boolean> callback) {
        inviteRequest(request("getChat"), "chat_id", chatId, chat -> {
            JSONObject type = chat.optJSONObject("type");
            if (type == null) {
                callback.accept(null);
                return;
            }
            boolean basic = "chatTypeBasicGroup".equals(type.optString("@type"));
            if (!basic && !"chatTypeSupergroup".equals(type.optString("@type"))) {
                callback.accept(null);
                return;
            }
            String key = basic ? "basic_group_id" : "supergroup_id";
            inviteRequest(request(basic ? "getBasicGroup" : "getSupergroup"), key, type.optLong(key), group -> {
                JSONObject status = group.optJSONObject("status");
                if (status == null) {
                    callback.accept(null);
                    return;
                }
                switch (status.optString("@type")) {
                    case "chatMemberStatusMember":
                    case "chatMemberStatusAdministrator":
                        callback.accept(true);
                        break;
                    case "chatMemberStatusCreator":
                    case "chatMemberStatusRestricted":
                        callback.accept(status.optBoolean("is_member"));
                        break;
                    default:
                        callback.accept(false);
                }
            });
        });
    }

    void previewInvitedChat(long chatId, long before,
                            java.util.function.BiConsumer<TelegramPublicContent, Long> callback) {
        inviteRequest(request("getChat"), "chat_id", chatId, chat -> {
            JSONObject type = chat.optJSONObject("type");
            if (type == null) {
                callback.accept(null, before);
                return;
            }
            long supergroup = type.optLong("supergroup_id");
            JSONObject history = request("getChatHistory");
            try {
                history.put("limit", 20).put("from_message_id", before).put("offset", 0).put("only_local", false);
            } catch (org.json.JSONException error) {
                callback.accept(null, before);
                return;
            }
            inviteRequest(history, "chat_id", chatId, response -> {
                org.json.JSONArray messages = response.optJSONArray("messages");
                if (messages == null) {
                    callback.accept(null, before);
                    return;
                }
                TelegramPublicContent result = new TelegramPublicContent();
                result.title = chat.optString("title");
                long oldest = 0;
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject message = messages.optJSONObject(i);
                    if (message == null) continue;
                    long id = message.optLong("id");
                    if (id <= 0 || (before != 0 && id >= before)) continue;
                    if (oldest == 0 || id < oldest) oldest = id;
                    long postId = id >> 20;
                    String address = supergroup > 0 && postId > 0 && (postId << 20) == id
                            ? "https://t.me/c/" + supergroup + "/" + postId
                            : "tdlib:" + chatId + "/" + id;
                    result.posts.add(previewPost(address, message));
                }
                callback.accept(result, oldest);
            });
        });
    }

    private void inviteRequest(JSONObject data, String key, Object value,
                               java.util.function.Consumer<JSONObject> callback) {
        try {
            data.put(key, value);
        } catch (org.json.JSONException error) {
            callback.accept(new JSONObject());
            return;
        }
        sendPreviewRequest(data, callback);
    }

    private void sendPreviewRequest(JSONObject data, java.util.function.Consumer<JSONObject> callback) {
        if (!running || flow.state() != TelegramAuthorizationFlow.State.READY) {
            callback.accept(new JSONObject());
            return;
        }
        java.util.concurrent.atomic.AtomicBoolean completed = new java.util.concurrent.atomic.AtomicBoolean();
        String key = Long.toString(requestIds.incrementAndGet());
        Runnable timeout = () -> {
            pending.remove(key);
            if (completed.compareAndSet(false, true)) callback.accept(new JSONObject());
        };
        main.postDelayed(timeout, 20_000);
        send(key, data, result -> {
            if (!completed.compareAndSet(false, true)) return;
            main.removeCallbacks(timeout);
            callback.accept(result);
        });
    }

    void previewRecentPosts(String username, java.util.function.Consumer<TelegramPublicContent> callback) {
        previewRecentPosts(username, 0, callback);
    }

    void previewRecentPosts(String username, long before, java.util.function.Consumer<TelegramPublicContent> callback) {
        if (!running || flow.state() != TelegramAuthorizationFlow.State.READY) {
            callback.accept(null);
            return;
        }
        try {
            JSONObject search = request("searchPublicChat").put("username", username);
            sendPreviewRequest(search, chat -> {
                if (!"chat".equals(chat.optString("@type"))) {
                    callback.accept(null);
                    return;
                }
                try {
                    JSONObject history = request("getChatHistory")
                            .put("chat_id", chat.getLong("id"))
                            .put("from_message_id", before == 0 ? 0 : TelegramMessageReference.toTdlibMessageId(before))
                            .put("offset", 0)
                            .put("limit", 20)
                            .put("only_local", false);
                    sendPreviewRequest(history, response -> {
                        org.json.JSONArray messages = response.optJSONArray("messages");
                        if (!"messages".equals(response.optString("@type")) || messages == null) {
                            callback.accept(null);
                            return;
                        }
                        TelegramPublicContent result = new TelegramPublicContent();
                        result.title = chat.optString("title");
                        for (int i = 0; i < messages.length(); i++) {
                            JSONObject message = messages.optJSONObject(i);
                            if (message == null) continue;
                            long id = message.optLong("id");
                            long postId = id >> 20;
                            if (postId <= 0 || (postId << 20) != id) continue;
                            if (before != 0 && postId >= before) continue;
                            result.posts.add(previewPost("https://t.me/" + username + "/" + postId, message));
                        }
                        callback.accept(result);
                    });
                } catch (org.json.JSONException error) {
                    callback.accept(null);
                }
            });
        } catch (org.json.JSONException error) {
            callback.accept(null);
        }
    }

    void previewMessage(TelegramLink link, java.util.function.BiConsumer<TelegramPublicContent, Boolean> callback) {
        if (!running || flow.state() != TelegramAuthorizationFlow.State.READY) {
            callback.accept(null, false);
            return;
        }
        java.util.concurrent.atomic.AtomicBoolean completed = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable timeout = () -> {
            if (completed.compareAndSet(false, true)) callback.accept(null, false);
        };
        main.postDelayed(timeout, 20_000);
        java.util.function.BiConsumer<TelegramPublicContent, Boolean> finish = (result, denied) -> {
            if (!completed.compareAndSet(false, true)) return;
            main.removeCallbacks(timeout);
            callback.accept(result, denied);
        };
        JSONObject get = request("getMessageLinkInfo");
        try {
            get.put("url", link.url.toString());
            sendPreviewRequest(get, info -> {
                if (completed.get()) return;
                JSONObject message = info.optJSONObject("message");
                if (message == null) {
                    finish.accept(null, info.optInt("code") == 403
                            || (info.has("is_accessible") && !info.optBoolean("is_accessible")));
                    return;
                }
                TelegramPublicContent result = new TelegramPublicContent();
                result.posts.add(previewPost(link.url.toString(), message));
                long album = message.optLong("media_album_id");
                if (album == 0 || link.url.getQuery() != null) {
                    finish.accept(result, false);
                    return;
                }
                try {
                    JSONObject history = request("getChatHistory");
                    history.put("chat_id", message.getLong("chat_id"));
                    history.put("from_message_id", message.getLong("id"));
                    history.put("offset", -9);
                    history.put("limit", 20);
                    history.put("only_local", false);
                    sendPreviewRequest(history, nearby -> {
                        if (completed.get()) return;
                        org.json.JSONArray items = nearby.optJSONArray("messages");
                        String prefix = link.url.toString().replaceFirst("/[0-9]+/?$", "/");
                        for (int i = 0; items != null && i < items.length(); i++) {
                            JSONObject member = items.optJSONObject(i);
                            if (member == null || member.optLong("media_album_id") != album) continue;
                            long id = member.optLong("id");
                            long postId = id >> 20;
                            if (id != message.optLong("id") && postId > 0 && (postId << 20) == id) {
                                result.posts.add(previewPost(prefix + postId, member));
                            }
                        }
                        finish.accept(result, false);
                    });
                } catch (org.json.JSONException error) {
                    finish.accept(result, false);
                }
            });
        } catch (org.json.JSONException error) {
            finish.accept(null, false);
        }
    }

    private static TelegramPublicContent.Post previewPost(String url, JSONObject message) {
        JSONObject content = message.optJSONObject("content");
        if (content == null) content = new JSONObject();
        String type = content.optString("@type");
        JSONObject formatted = content.optJSONObject("messageText".equals(type) ? "text" : "caption");
        String text = formatted == null ? "" : formatted.optString("text");
        JSONObject document = content.optJSONObject("document");
        long date = message.optLong("date");
        String timestamp = date > 0 ? java.time.Instant.ofEpochSecond(date).toString() : "";
        boolean video = "messageVideo".equals(type)
                || (document != null && document.optString("mime_type").startsWith("video/"));
        TelegramPublicContent.Post post = new TelegramPublicContent.Post(url, "", timestamp, text, "", video);
        org.json.JSONArray entities = formatted == null ? null : formatted.optJSONArray("entities");
        for (int i = 0; entities != null && i < entities.length(); i++) {
            JSONObject entity = entities.optJSONObject(i);
            JSONObject linkType = entity == null ? null : entity.optJSONObject("type");
            if (linkType == null || !"textEntityTypeTextUrl".equals(linkType.optString("@type"))) continue;
            int start = entity.optInt("offset", -1);
            post.addLink(start, start + entity.optInt("length"), linkType.optString("url"));
        }
        post.canSave = message.optBoolean("can_be_saved", true);
        post.saveVerified = message.optBoolean("can_be_saved", false);
        JSONObject audio = content.optJSONObject("audio");
        if (audio != null) post.attachment = "Âm thanh · " + audio.optString("file_name", "Tệp âm thanh");
        if (document != null && !video) post.attachment = "Tài liệu · " + document.optString("file_name", "Tệp đính kèm");
        JSONObject photo = content.optJSONObject("photo");
        if (photo != null) {
            post.attachment = "Ảnh";
            org.json.JSONArray sizes = photo.optJSONArray("sizes");
            int best = 0;
            for (int i = 0; sizes != null && i < sizes.length(); i++) {
                JSONObject size = sizes.optJSONObject(i);
                if (size == null) continue;
                int width = Math.max(size.optInt("width"), size.optInt("height"));
                int file = previewFileId(size.optJSONObject("photo"));
                if (file != 0 && (best == 0 || (best < 800 && width > best) || (width >= 800 && width < best))) {
                    best = width;
                    post.previewFile = file;
                }
            }
        }
        JSONObject media = content.optJSONObject("video");
        if (video && media == null) media = document;
        JSONObject thumbnail = media == null ? null : media.optJSONObject("thumbnail");
        if (thumbnail != null) post.previewFile = previewFileId(thumbnail.optJSONObject("file"));
        return post;
    }

    private static int previewFileId(JSONObject file) {
        if (file == null) return 0;
        long size = Math.max(file.optLong("size"), file.optLong("expected_size"));
        return size > 0 && size <= 2 * 1024 * 1024 ? file.optInt("id") : 0;
    }

    void downloadPreview(int fileId, java.util.function.Consumer<java.io.File> callback) {
        if (!running || flow.state() != TelegramAuthorizationFlow.State.READY) return;
        try {
            send(request("downloadFile").put("file_id", fileId).put("priority", 1)
                    .put("offset", 0).put("limit", 0).put("synchronous", true), result -> {
                JSONObject local = result.optJSONObject("local");
                if (local == null || !local.optBoolean("is_downloading_completed")) return;
                java.io.File file = new java.io.File(local.optString("path"));
                if (file.isFile() && file.length() <= 2 * 1024 * 1024) callback.accept(file);
            });
        } catch (org.json.JSONException ignored) {
            // The post remains readable when its preview cannot be downloaded.
        }
    }

    private void onMessage(JSONObject message, MessageVideoResult callback) {
        if (!"message".equals(message.optString("@type"))) {
            callback.finished(null, messageError(message, UiText.label("telegram.post_access_failed")));
            return;
        }
        if (message.has("can_be_saved")) {
            if (message.optBoolean("can_be_saved", false)) downloadVideoFile(message, callback, false);
            else callback.finished(null, SAVE_RESTRICTED);
            return;
        }
        try {
            JSONObject request = request("getMessageProperties");
            request.put("chat_id", message.getLong("chat_id"));
            request.put("message_id", message.getLong("id"));
            send(request, properties -> {
                if ("messageProperties".equals(properties.optString("@type"))
                        && properties.optBoolean("can_be_saved", false)) {
                    downloadVideoFile(message, callback, false);
                } else {
                    callback.finished(null, SAVE_PERMISSION_UNVERIFIED);
                }
            });
        } catch (Exception error) {
            callback.finished(null, SAVE_PERMISSION_UNVERIFIED);
        }
    }

    private void downloadVideoFile(JSONObject message, MessageVideoResult callback, boolean playback) {
        if (callback.isCancelled()) return;
        if (!running || flow.state() != TelegramAuthorizationFlow.State.READY || logoutCompletion != null) {
            callback.finished(null, UiText.label("telegram.session_closed"));
            return;
        }
        JSONObject content = message.optJSONObject("content");
        JSONObject video = null;
        if (content != null && "messageVideo".equals(content.optString("@type"))) {
            video = content.optJSONObject("video");
        } else if (playback && content != null && "messageDocument".equals(content.optString("@type"))) {
            JSONObject document = content.optJSONObject("document");
            if (document != null && document.optString("mime_type").startsWith("video/")) {
                video = document;
            }
        }
        if (video == null) {
            callback.finished(null, UiText.label("telegram.file_video_missing"));
            return;
        }
        JSONObject file = video.optJSONObject("video");
        if (file == null && playback) file = video.optJSONObject("document");
        if (file == null) {
            callback.finished(null, UiText.label("telegram.video_metadata_missing"));
            return;
        }
        long size = Math.max(file.optLong("size", 0), file.optLong("expected_size", 0));
        if (!(callback instanceof VideoStreamResult) && size > LIMIT_BYTES) {
            callback.finished(null, UiText.label("telegram.video_download_too_large"));
            return;
        }
        int id = file.optInt("id", -1);
        if (id <= 0) {
            callback.finished(null, UiText.label("telegram.video_file_id_missing"));
            return;
        }
        if (callback instanceof VideoStreamResult) {
            VideoStreamResult stream = (VideoStreamResult) callback;
            if (downloads.putIfAbsent(id, stream) == null) {
                stream.opened(new TdVideoStream(id, file, stream));
            } else {
                stream.finished(null, UiText.label("telegram.video_download_busy"));
            }
            return;
        }
        if (size > 0) {
            JSONObject local = file.optJSONObject("local");
            long localBytes = local == null ? 0 : Math.max(0, local.optLong("downloaded_size"));
            long remaining = Math.max(0, size - localBytes);
            try {
                StorageSpace.require(context.getNoBackupFilesDir(),
                        remaining + (playback ? 0 : size) + StorageSpace.VIDEO_RESERVE);
            } catch (java.io.IOException insufficient) {
                callback.finished(null, insufficient.getMessage());
                return;
            }
        }
        if (downloads.putIfAbsent(id, callback) != null) {
            callback.finished(null, UiText.label("telegram.video_download_busy"));
            return;
        }
        try {
            JSONObject request = request("downloadFile");
            request.put("file_id", id);
            request.put("priority", 16);
            request.put("offset", 0);
            request.put("limit", 0);
            request.put("synchronous", false);
            send(request, result -> {
                if ("error".equals(result.optString("@type"))) {
                    if (downloads.remove(id, callback)) callback.finished(null, messageError(result, UiText.label("telegram.file_download_failed")));
                } else onFile(result);
            });
        } catch (Exception error) {
            downloads.remove(id, callback);
            callback.finished(null, UiText.label("telegram.video_download_request_failed"));
        }
    }

    private void onFile(JSONObject file) {
        if (file == null || !"file".equals(file.optString("@type"))) return;
        int id = file.optInt("id", -1);
        MessageVideoResult callback = downloads.get(id);
        if (callback == null || callback instanceof VideoStreamResult) return;
        if (Math.max(file.optLong("size", 0), file.optLong("expected_size", 0)) > LIMIT_BYTES) {
            if (!downloads.remove(id, callback)) return;
            main.post(() -> callback.finished(null, UiText.label("telegram.video_download_too_large")));
            return;
        }
        JSONObject local = file.optJSONObject("local");
        if (local != null && local.optBoolean("is_downloading_completed", false)) {
            if (!downloads.remove(id, callback)) return;
            String path = local.optString("path", "");
            main.post(() -> callback.finished(path.isEmpty() ? null : path,
                    path.isEmpty() ? UiText.label("telegram.no_download_path") : null));
        } else if (local != null) {
            long bytes = local.optLong("downloaded_size");
            long total = Math.max(file.optLong("size"), file.optLong("expected_size"));
            main.post(() -> {
                if (!callback.isCancelled()) callback.progress(bytes, total);
            });
        }
    }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private final class TdVideoStream implements VideoStream, TelegramVideoDataSource.RangeReader {
        private final int id;
        private final JSONObject initialFile;
        private final VideoStreamResult owner;
        private volatile boolean released;
        private boolean requestedRange;

        TdVideoStream(int id, JSONObject initialFile, VideoStreamResult owner) {
            this.id = id;
            this.initialFile = initialFile;
            this.owner = owner;
        }

        @Override public androidx.media3.datasource.DataSource.Factory dataSourceFactory() {
            return () -> new TelegramVideoDataSource(this, initialFile);
        }

        @Override public boolean closed() {
            return released || !running || logoutCompletion != null
                    || flow.state() != TelegramAuthorizationFlow.State.READY || downloads.get(id) != owner;
        }

        @Override public JSONObject file(long offset, long limit)
                throws java.io.IOException, InterruptedException {
            var response = new java.util.concurrent.CompletableFuture<JSONObject>();
            String key = Long.toString(requestIds.incrementAndGet());
            synchronized (this) {
                if (closed()) throw new java.io.InterruptedIOException();
                try {
                    JSONObject query = request(limit == 0 ? "getFile" : "downloadFile").put("file_id", id);
                    if (limit > 0) {
                        query.put("priority", 16).put("offset", offset).put("limit", limit)
                                .put("synchronous", false);
                        requestedRange = true;
                    }
                    send(key, query, response::complete);
                } catch (org.json.JSONException invalid) {
                    throw new java.io.IOException(invalid);
                }
            }
            try {
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
                while (!closed()) {
                    try {
                        JSONObject result = response.get(150, java.util.concurrent.TimeUnit.MILLISECONDS);
                        if (!"file".equals(result.optString("@type"))) {
                            throw new java.io.IOException("TDLib could not read the video range");
                        }
                        return result;
                    } catch (java.util.concurrent.TimeoutException timeout) {
                        if (System.nanoTime() >= deadline) throw new java.io.IOException(timeout);
                    }
                }
                throw new java.io.InterruptedIOException();
            } catch (java.util.concurrent.ExecutionException failed) {
                throw new java.io.IOException(failed);
            } finally {
                pending.remove(key);
            }
        }

        @Override public synchronized void close() {
            if (released) return;
            released = true;
            if (downloads.get(id) != owner) return;
            try {
                if (requestedRange && running) {
                    send(request("cancelDownloadFile").put("file_id", id)
                            .put("only_if_pending", false), ignored -> {});
                }
            } catch (org.json.JSONException ignored) {
                // ExoPlayer has already released the stream.
            } finally {
                downloads.remove(id, owner);
            }
        }
    }

    @Override public void cancelMessageVideo(MessageVideoResult callback) {
        downloads.forEach((id, waiting) -> {
            if (waiting != callback || !downloads.remove(id, waiting)) return;
            JSONObject cancel = request("cancelDownloadFile");
            try {
                cancel.put("file_id", id);
                cancel.put("only_if_pending", false);
                send(cancel, ignored -> {});
            } catch (org.json.JSONException ignored) {
                // The UI has already dropped this transfer's callback.
            }
        });
    }

    private String messageError(JSONObject response, String fallback) {
        // Only use the sanitized TDLib code, not raw text or private message content.
        return fallback + " (TDLib " + response.optInt("code", -1) + ")";
    }

    @Override public void logoutAndClearSession(Completion callback) {
        if (!running || !nativeLoaded || logoutCompletion != null) {
            callback.finished(UiText.label("telegram.sign_out_state_invalid"));
            return;
        }
        logoutCompletion = callback;
        send(request("logOut"), response -> {
            if (!"ok".equals(response.optString("@type"))) {
                finishLogout(messageError(response, UiText.label("telegram.sign_out_error")));
            }
        });
    }

    private void finishLogout(String error) {
        Completion completion = logoutCompletion;
        logoutCompletion = null;
        if (completion != null) completion.finished(error);
    }
}
