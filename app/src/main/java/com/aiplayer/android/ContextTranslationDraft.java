package com.aiplayer.android;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class ContextTranslationDraft {
    final String previousTarget;
    final String glossary;
    String model;
    final boolean replace;
    final boolean direct;
    final List<Row> rows = new ArrayList<>();
    boolean unfinished = true;

    ContextTranslationDraft(String previousTarget, String glossary, String model,
                            boolean replace, boolean direct) {
        this.previousTarget = previousTarget;
        this.glossary = glossary;
        this.model = model;
        this.replace = replace;
        this.direct = direct;
    }

    static final class Row {
        final int index;
        final JSONArray baseline;
        final String proposedSource;
        String text;
        boolean contextual;

        Row(int index, JSONArray baseline, String proposedSource) {
            this.index = index;
            this.baseline = baseline;
            this.proposedSource = proposedSource;
        }

        boolean matches(List<TranscriptCue> cues) {
            return index >= 0 && index < cues.size()
                    && baseline.toString().equals(snapshot(cues.get(index)).toString());
        }

        boolean changed() {
            return text != null && (!text.equals(baseline.optString(3, ""))
                    || !proposedSource.equals(baseline.optString(2)) || baseline.optBoolean(5));
        }

        boolean protectedEdit() {
            return "MANUAL".equals(baseline.optString(4));
        }
    }

    static JSONArray snapshot(TranscriptCue cue) {
        return new JSONArray().put(cue.startMs).put(cue.endMs).put(cue.sourceText)
                .put(cue.targetText == null ? "" : cue.targetText).put(cue.translationOrigin.name())
                .put(cue.translationNeedsReview).put(cue.translationPending).put(cue.translatedDirectly);
    }

    String encode() throws JSONException {
        JSONArray data = new JSONArray();
        for (Row row : rows) {
            data.put(new JSONArray().put(row.index).put(row.baseline).put(row.proposedSource)
                    .put(row.text).put(row.contextual));
        }
        return new JSONObject().put("target", previousTarget).put("glossary", glossary)
                .put("model", model).put("replace", replace).put("direct", direct)
                .put("unfinished", unfinished).put("rows", data).toString();
    }

    static ContextTranslationDraft decode(String value) throws JSONException {
        JSONObject state = new JSONObject(value);
        ContextTranslationDraft draft = new ContextTranslationDraft(state.isNull("target") ? null : state.getString("target"),
                state.getString("glossary"), state.getString("model"), state.optBoolean("replace"),
                state.optBoolean("direct"));
        draft.unfinished = state.optBoolean("unfinished");
        JSONArray data = state.getJSONArray("rows");
        for (int i = 0; i < data.length(); i++) {
            JSONArray entry = data.getJSONArray(i);
            Row row = new Row(entry.getInt(0), entry.getJSONArray(1), entry.getString(2));
            row.text = entry.isNull(3) ? null : entry.getString(3);
            row.contextual = entry.optBoolean(4);
            draft.rows.add(row);
        }
        return draft;
    }
}
