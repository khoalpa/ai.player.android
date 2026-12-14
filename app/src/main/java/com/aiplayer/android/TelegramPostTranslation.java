package com.aiplayer.android;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.common.model.RemoteModelManager;
import com.google.mlkit.nl.languageid.LanguageIdentification;
import com.google.mlkit.nl.languageid.LanguageIdentifier;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.TranslateRemoteModel;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** On-device translation of Telegram captions. */
final class TelegramPostTranslation {
    // Keep line breaks, visible URLs, tags, mentions and emoji sequences out of the model.
    private static final Pattern PROTECTED = Pattern.compile(
            "(?i)(?:https?://|tg://|www\\.|t\\.me/)\\S+|[#@][\\p{L}\\p{M}\\p{N}_]+"
            + "|\\R|[0-9#*]\\uFE0F?\\u20E3|[\\p{So}\\uFE0F\\u200D\\x{1F3FB}-\\x{1F3FF}"
            + "\\x{E0020}-\\x{E007F}]+");

    private final SharedPreferences cache;
    private final Set<Translator> active = new HashSet<>();
    private final Map<String, Task<Void>> modelDownloads = new HashMap<>();
    private LanguageIdentifier identifier;
    private boolean closed;

    private final OfflineModels offline;

    TelegramPostTranslation(Context context, OfflineModels offline) {
        this.offline = offline;
        cache = context.getSharedPreferences("telegram_post_translation_vi", Context.MODE_PRIVATE);
    }

    Task<String> identify(String text) {
        String sample = PROTECTED.matcher(text).replaceAll(" ").trim();
        if (identifier == null) identifier = LanguageIdentification.getClient();
        return identifier.identifyLanguage(sample);
    }

    static boolean hasText(String text) {
        return PROTECTED.matcher(text).replaceAll(" ").codePoints().anyMatch(Character::isLetter);
    }

    static String supportedCode(String language) {
        return language == null ? null : TranslateLanguage.fromLanguageTag(language);
    }

    private M2mModelStore selected(String source, String target) {
        return offline.defaults.translation(ModelPreferences.Task.TELEGRAM, offline, source, target);
    }

    Task<Boolean> modelsReady(String source, String target) {
        if (selected(source, target) != null) return Tasks.forResult(true);
        return RemoteModelManager.getInstance().getDownloadedModels(TranslateRemoteModel.class)
                .onSuccessTask(models -> Tasks.forResult((!OfflineModels.needsTranslationModel(target) || models.contains(model(target)))
                        && (!OfflineModels.needsTranslationModel(source) || models.contains(model(source)))));
    }

    private static TranslateRemoteModel model(String language) {
        return new TranslateRemoteModel.Builder(language).build();
    }

    Task<Void> downloadModels(String source, String target) {
        return Tasks.whenAll(downloadModel(source), downloadModel(target));
    }

    private Task<Void> downloadModel(String language) {
        if (!OfflineModels.needsTranslationModel(language)) return Tasks.forResult(null);
        Task<Void> pending = modelDownloads.get(language);
        if (pending != null && !pending.isComplete()) return pending;
        Task<Void> download = RemoteModelManager.getInstance().download(model(language),
                new DownloadConditions.Builder().build());
        modelDownloads.put(language, download);
        download.addOnCompleteListener(result -> modelDownloads.remove(language, download));
        return download;
    }

    String selectedSource(String url, String text) {
        return supportedCode(cachedValue("source:" + url, text));
    }

    void selectSource(String url, String text, String source) {
        cache.edit().putString("source:" + url, fingerprint(text) + "\n" + source).apply();
    }

    String selectedSpeechLanguage(String url, String text) {
        return cachedValue("speech:" + url, text);
    }

    void selectSpeechLanguage(String url, String text, String language) {
        cache.edit().putString("speech:" + url, fingerprint(text) + "\n" + language).apply();
    }

    String cached(String url, String text, String source, String target) {
        M2mModelStore model = selected(source, target);
        String key = translationKey(url, source, target);
        if (model != null) return cachedValue(model.id + ":" + key, text);
        String translation = cachedValue(key, text);
        if (translation == null && TranslateLanguage.VIETNAMESE.equals(target)) {
            return cachedValue(source + ":" + url, text);
        }
        return translation;
    }

    private static String translationKey(String url, String source, String target) {
        return "translation:" + target + ":" + source + ":" + url;
    }

    private String cachedValue(String key, String text) {
        String stored = cache.getString(key, "");
        String prefix = fingerprint(text) + "\n";
        return stored.startsWith(prefix) ? stored.substring(prefix.length()) : null;
    }

    Task<String> translate(String url, String text, String source, String target) {
        if (closed) return Tasks.forCanceled();
        M2mModelStore model = selected(source, target);
        if (model != null) {
            M2mTranslation engine = new M2mTranslation(model);
            return translateText(part -> engine.translate(source, target, part), text).addOnCompleteListener(result -> {
                engine.close();
                if (!closed && result.isSuccessful()) {
                    cache.edit().putString(model.id + ":" + translationKey(url, source, target),
                            fingerprint(text) + "\n" + result.getResult()).apply();
                }
            });
        }
        Translator translator = Translation.getClient(new TranslatorOptions.Builder()
                .setSourceLanguage(source).setTargetLanguage(target).build());
        active.add(translator);
        return translateText(translator::translate, text).addOnCompleteListener(result -> {
            if (active.remove(translator)) translator.close();
            if (!closed && result.isSuccessful()) {
                cache.edit().putString(translationKey(url, source, target),
                                fingerprint(text) + "\n" + result.getResult())
                        .remove(url).apply();
            }
        });
    }

    private interface Engine { Task<String> translate(String text); }

    private Task<String> translateText(Engine translator, String text) {
        Matcher matcher = PROTECTED.matcher(text);
        Task<StringBuilder> result = Tasks.forResult(new StringBuilder());
        int start = 0;
        while (matcher.find()) {
            result = appendTranslation(result, translator, text.substring(start, matcher.start()), matcher.group());
            start = matcher.end();
        }
        return appendTranslation(result, translator, text.substring(start), "")
                .onSuccessTask(builder -> Tasks.forResult(builder.toString()));
    }

    private Task<StringBuilder> appendTranslation(Task<StringBuilder> previous, Engine translator,
                                                  String text, String suffix) {
        return previous.onSuccessTask(builder -> {
            if (closed) return Tasks.forCanceled();
            String content = text.trim();
            if (content.codePoints().noneMatch(Character::isLetter)) {
                return Tasks.forResult(builder.append(text).append(suffix));
            }
            int start = text.indexOf(content);
            return translator.translate(content).onSuccessTask(translated -> {
                if (translated.trim().isEmpty()) {
                    return Tasks.forException(new IllegalStateException("Empty translation"));
                }
                return Tasks.forResult(builder.append(text, 0, start).append(translated)
                        .append(text, start + content.length(), text.length()).append(suffix));
            });
        });
    }

    static String fingerprint(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    void close() {
        closed = true;
        if (identifier != null) identifier.close();
        for (Translator translator : active) translator.close();
        active.clear();
    }
}
