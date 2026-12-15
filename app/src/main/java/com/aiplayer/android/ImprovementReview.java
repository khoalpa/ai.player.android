package com.aiplayer.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

final class ImprovementReview {
    enum Stage { QUEUED, SCAN, PREPARE, GENERATE, REVIEW, STOPPED, FAILED }

    final String video;
    final String identity;
    final String name;
    final boolean translation;
    final String language;
    final String rules;
    final Map<Integer, Entry> entries = new LinkedHashMap<>();
    final java.util.Set<Integer> remaining = new java.util.LinkedHashSet<>();
    String snapshotId = "";
    Stage stage = Stage.QUEUED;
    String modelSource = "";
    String modelLabel = "";
    String backendUsed = "";
    String error = "";
    int checked;
    int total;
    int skipped;
    int manual;
    int completed;
    int batchSize;
    int current = -1;
    long currentTime;
    long started;
    long stepStarted;
    long elapsed;
    long completedTime;
    int timedSamples;
    long updatedAt;

    ImprovementReview(String video, String identity, String name, boolean translation,
                      String language, String rules, int total) {
        this.video = video;
        this.identity = identity;
        this.name = name;
        this.translation = translation;
        this.language = language;
        this.rules = rules;
        this.total = total;
    }

    boolean running() {
        return stage == Stage.QUEUED || stage == Stage.SCAN
                || stage == Stage.PREPARE || stage == Stage.GENERATE;
    }

    String titleKey() {
        return translation ? "transcript.improve_translation" : "transcript.improve_original";
    }

    static String fingerprint(TranscriptCue cue) {
        return new JSONArray().put(cue.startMs).put(cue.endMs).put(cue.sourceText)
                .put(cue.targetText).put(cue.sourceEdited).put(cue.translationOrigin.name())
                .put(cue.translationNeedsReview).put(cue.translationPending).toString();
    }

    static final class Entry {
        final int index;
        final long time;
        final String fingerprint;
        final String source;
        final String before;
        String after;
        String issue;
        boolean contentChanged;
        boolean generatedTranslation;
        boolean pending;
        String error = "";

        Entry(int index, TranscriptCue cue, boolean translation, TranscriptImprovements.Suggestion suggestion) {
            this(index, cue.startMs, fingerprint(cue), cue.sourceText,
                    translation ? java.util.Objects.toString(cue.targetText, "") : cue.sourceText,
                    suggestion == null ? null : suggestion.after, suggestion == null ? "" : suggestion.issue,
                    suggestion != null && suggestion.contentChanged);
        }

        private Entry(int index, long time, String fingerprint, String source, String before,
                      String after, String issue, boolean contentChanged) {
            this.index = index;
            this.time = time;
            this.fingerprint = fingerprint;
            this.source = source;
            this.before = before;
            this.after = after;
            this.issue = issue;
            this.contentChanged = contentChanged;
        }

        boolean matches(java.util.List<TranscriptCue> cues) {
            return index >= 0 && index < cues.size()
                    && fingerprint.equals(ImprovementReview.fingerprint(cues.get(index)));
        }

        boolean hasProposal() {
            return after != null && !after.equals(before);
        }

        TranscriptImprovements.Suggestion suggestion() {
            return new TranscriptImprovements.Suggestion(index, before, after == null ? before : after,
                    issue, contentChanged, generatedTranslation);
        }
    }

    String serialize() throws JSONException {
        JSONArray rows = new JSONArray();
        for (Entry entry : entries.values()) {
            rows.put(new JSONObject().put("index", entry.index).put("time", entry.time)
                    .put("fingerprint", entry.fingerprint).put("source", entry.source)
                    .put("before", entry.before).put("after", entry.after)
                    .put("issue", entry.issue).put("contentChanged", entry.contentChanged)
                    .put("generatedTranslation", entry.generatedTranslation)
                    .put("pending", entry.pending).put("error", entry.error));
        }
        return new JSONObject().put("video", video).put("identity", identity).put("name", name)
                .put("remaining", new JSONArray(remaining)).put("snapshotId", snapshotId)
                .put("translation", translation).put("language", language).put("rules", rules)
                .put("stage", running() ? Stage.STOPPED.name() : stage.name())
                .put("modelSource", modelSource).put("modelLabel", modelLabel).put("backendUsed", backendUsed)
                .put("error", error).put("checked", checked)
                .put("total", total).put("skipped", skipped).put("manual", manual).put("completed", completed)
                .put("batchSize", batchSize).put("elapsed", elapsed).put("updatedAt", updatedAt)
                .put("rows", rows).toString();
    }

    static ImprovementReview restore(String value) {
        if (value == null) return null;
        try {
            JSONObject data = new JSONObject(value);
            ImprovementReview result = new ImprovementReview(data.getString("video"), data.getString("identity"),
                    data.optString("name"), data.getBoolean("translation"), data.optString("language"),
                    data.optString("rules"), data.getInt("total"));
            result.stage = Stage.valueOf(data.getString("stage"));
            result.snapshotId = data.optString("snapshotId");
            JSONArray remaining = data.optJSONArray("remaining");
            if (remaining != null) {
                for (int i = 0; i < remaining.length(); i++) result.remaining.add(remaining.getInt(i));
            }
            result.modelSource = data.optString("modelSource");
            result.modelLabel = data.optString("modelLabel");
            result.backendUsed = data.optString("backendUsed");
            result.error = data.optString("error");
            result.checked = data.optInt("checked");
            result.skipped = data.optInt("skipped");
            result.manual = data.optInt("manual");
            result.completed = data.optInt("completed");
            result.batchSize = data.optInt("batchSize");
            result.elapsed = data.optLong("elapsed");
            result.updatedAt = data.optLong("updatedAt");
            JSONArray rows = data.getJSONArray("rows");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                Entry entry = new Entry(row.getInt("index"), row.getLong("time"), row.getString("fingerprint"),
                        row.getString("source"), row.getString("before"),
                        row.isNull("after") ? null : row.getString("after"),
                        row.optString("issue"), row.optBoolean("contentChanged"));
                entry.pending = row.optBoolean("pending");
                entry.generatedTranslation = row.optBoolean("generatedTranslation");
                entry.error = row.optString("error");
                result.entries.put(entry.index, entry);
            }
            return result;
        } catch (JSONException | IllegalArgumentException error) {
            return null;
        }
    }
}
