package com.aiplayer.android;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ContextTranslationDraftTest {
    @Test public void restoresPartialDraftWithMissingRowsAndNoPreviousLanguage() throws Exception {
        TranscriptCue cue = new TranscriptCue(100, 200, "Hello");
        ContextTranslationDraft draft = new ContextTranslationDraft(null, "Hello = Chào", "hash", false, true);
        draft.rows.add(new ContextTranslationDraft.Row(0, ContextTranslationDraft.snapshot(cue), cue.sourceText));

        ContextTranslationDraft restored = ContextTranslationDraft.decode(draft.encode());

        assertNull(restored.previousTarget);
        assertNull(restored.rows.get(0).text);
        assertTrue(restored.unfinished);
        assertTrue(restored.direct);
        assertTrue(restored.rows.get(0).matches(Collections.singletonList(cue)));
    }

    @Test public void savedSuggestionCannotOverwriteAnEditMadeAfterTheDraft() throws Exception {
        TranscriptCue cue = new TranscriptCue(100, 200, "Hello");
        cue.setTranslation("Xin chào", TranscriptCue.TranslationOrigin.MANUAL);
        ContextTranslationDraft draft = new ContextTranslationDraft("vi", "", "hash", true, false);
        ContextTranslationDraft.Row row = new ContextTranslationDraft.Row(
                0, ContextTranslationDraft.snapshot(cue), "Hello");
        row.text = "Chào bạn";
        row.contextual = true;
        draft.rows.add(row);

        ContextTranslationDraft.Row restored = ContextTranslationDraft.decode(draft.encode()).rows.get(0);
        assertEquals("Chào bạn", restored.text);
        assertTrue(restored.changed());
        assertTrue(restored.protectedEdit());
        assertTrue(restored.matches(Collections.singletonList(cue)));
        cue.setTranslation("Chào anh", TranscriptCue.TranslationOrigin.MANUAL);
        assertFalse(restored.matches(Collections.singletonList(cue)));
    }
}
