package com.aiplayer.android;

import android.net.Uri;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Recovery data for a user-started whole-video task. */
final class VideoTaskCheckpoint {
    final Uri video;
    final String identity;
    final String name;
    final String source;
    final String target;
    final String model;
    final int audioTrack;
    final boolean replace;
    final boolean retry;
    final List<TranscriptCue> recognized = new ArrayList<>();

    VideoTaskCheckpoint(Uri video, String identity, String name, String source, String target,
                        String model, int audioTrack, boolean replace, boolean retry) {
        this.video = video;
        this.identity = identity;
        this.name = name;
        this.source = source;
        this.target = target;
        this.model = model;
        this.audioTrack = audioTrack;
        this.replace = replace;
        this.retry = retry;
    }

    M2mModelStore translationModel(OfflineModels models) {
        M2mModelStore selected = models.translationModel(model);
        if (selected != null) return selected;
        // Resolve an obsolete or automatic choice exactly as a new subtitle job.
        return models.defaults.translation(ModelPreferences.Task.SENTENCE, models,
                LanguageUtils.recognitionLanguage(source, "auto"), target);
    }

    boolean modelAvailable(OfflineModels models) {
        if (target != null) {
            M2mModelStore selected = translationModel(models);
            return canResumeTranslation(models.readyForTranslation(selected), models.m2mInstall(selected).active,
                    !selected.ml && TranslationFallback.enabled(selected.app,
                            LanguageUtils.recognitionLanguage(source, "auto"), target));
        }
        return acceptsSpeechModel(model, models.vosk.availableModelKeys(source));
    }

    static boolean canResumeTranslation(boolean ready, boolean busy, boolean backupEnabled) {
        return !busy && (ready || backupEnabled);
    }

    static boolean acceptsSpeechModel(String model, List<String> installed) {
        return ModelPreferences.isLegacySpeech(model) ? !installed.isEmpty() : model != null && installed.contains(model);
    }

    long audioPosition() {
        return recognized.isEmpty() ? 0 : recognized.get(recognized.size() - 1).endMs;
    }

    String encode() {
        try {
            JSONArray cues = new JSONArray();
            for (TranscriptCue cue : recognized) {
                cues.put(new JSONArray().put(cue.startMs).put(cue.endMs).put(cue.sourceText)
                        .put(cue.wordStarts).put(cue.sentence));
            }
            return new JSONObject().put("video", video.toString()).put("identity", identity)
                    .put("name", name).put("source", source).put("target", target).put("model", model)
                    .put("track", audioTrack).put("replace", replace).put("retry", retry)
                    .put("cues", cues).toString();
        } catch (JSONException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static VideoTaskCheckpoint read(String json) {
        if (json == null) return null;
        try {
            JSONObject data = new JSONObject(json);
            VideoTaskCheckpoint task = new VideoTaskCheckpoint(Uri.parse(data.getString("video")),
                    data.getString("identity"), data.optString("name"), data.optString("source"),
                    data.optString("target", null), data.optString("model", null),
                    data.getInt("track"), data.optBoolean("replace"), data.optBoolean("retry"));
            JSONArray cues = data.getJSONArray("cues");
            for (int i = 0; i < cues.length(); i++) {
                JSONArray row = cues.getJSONArray(i);
                TranscriptCue cue = new TranscriptCue(row.getLong(0), row.getLong(1), row.getString(2));
                cue.wordStarts = row.optJSONArray(3);
                cue.sentence = row.optBoolean(4);
                task.recognized.add(cue);
            }
            return task;
        } catch (JSONException ex) {
            return null;
        }
    }
}
