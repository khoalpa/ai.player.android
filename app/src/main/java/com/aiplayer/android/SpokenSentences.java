package com.aiplayer.android;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/** Converts finalized recognition words into stable, media-timed sentences. */
final class SpokenSentences {
    private final LanguageSegmentationProfile profile;
    private final AdaptivePauseDetector pauses = new AdaptivePauseDetector();

    private static final class Word {
        final String text;
        final long start;
        final long end;

        Word(String text, long start, long end) {
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }

    private final List<Word> pending = new ArrayList<>();
    private final List<TranscriptCue> cues;
    private int chars;
    private final boolean chinese, japanese, korean, english, vietnamese, live;
    private final VietnameseSpeechRate vietnameseRate = new VietnameseSpeechRate();
    private final EnglishSpeechRate englishRate = new EnglishSpeechRate();
    private final KoreanSpeechRate koreanRate = new KoreanSpeechRate();
    private final JapaneseSpeechRate japaneseRate = new JapaneseSpeechRate();
    private final SlangNormalizer slang;
    private final ChineseSpeechRate rate = new ChineseSpeechRate();
    private int thresholdMs = 500;

    SpokenSentences(List<TranscriptCue> cues) {
        this(cues, "");
    }

    SpokenSentences(List<TranscriptCue> cues, String language) {
        this(cues, language, false, null);
    }

    SpokenSentences(List<TranscriptCue> cues, String language, boolean live, SlangNormalizer slang) {
        this.live = live;
        this.slang = slang;
        this.cues = cues;
        profile = LanguageSegmentationProfile.of(language);
        vietnamese = "vi".equals(profile.locale.getLanguage());
        english = "en".equals(profile.locale.getLanguage());
        korean = "ko".equals(profile.locale.getLanguage());
        japanese = "ja".equals(profile.locale.getLanguage());
        chinese = "zh".equals(profile.locale.getLanguage());
    }

    void add(String text, long start, long end) {
        if (text.isEmpty()) return;
        if (chinese || japanese || korean || english || vietnamese) {
            addOptimized(text, start, end);
            return;
        }
        if (!pending.isEmpty()) {
            Word last = pending.get(pending.size() - 1);
            start = Math.max(start, last.start);
            int threshold = pauses.threshold(profile.pauseMs, start, last.start, last.end);
            resolveLookahead(text);
            int score = SentenceBoundaryScorer.score(profile, context(pending.size()), text,
                    start - last.end, threshold, chars);
            if (start > last.start && score >= 80) {
                emit(pending.size(), start);
            }
        }
        if (pending.isEmpty() && !cues.isEmpty()) {
            start = Math.max(start, cues.get(cues.size() - 1).endMs);
        }
        end = Math.max(start + 1, end);
        while (!pending.isEmpty() && start > pending.get(0).start
                && (end - pending.get(0).start > profile.durationMs
                || chars + separator(text) + text.length() > profile.chars)) {
            int cut = pending.size();
            long best = score(pending.get(cut - 1), text, start);
            for (int i = cut - 1; i >= (pending.size() + 1) / 2; i--) {
                Word next = pending.get(i);
                long score = score(pending.get(i - 1), next.text, next.start);
                if (next.start > pending.get(0).start && score > best) {
                    best = score;
                    cut = i;
                }
            }
            emit(cut, cut == pending.size() ? start : pending.get(cut).start);
        }
        chars += separator(text) + text.length();
        pending.add(new Word(text, start, end));
    }

    // Vosk can return a multi-word starter (e.g. "ngày mai") as separate tokens.
    // Revisit only the uncommitted tail; previously streamed cues must remain stable.
    private void resolveLookahead(String incoming) {
        String right = incoming;
        for (int i = pending.size() - 1; i >= Math.max(1, pending.size() - 4); i--) {
            Word next = pending.get(i);
            right = next.text + (MultilingualSentenceSegmenter.joinDirectly(next.text, right) ? "" : " ") + right;
            if (next.start <= pending.get(0).start || !profile.starter.matcher(right).find()) continue;
            String left = context(i);
            if (SentenceBoundaryScorer.score(profile, left, right, next.start - pending.get(i - 1).end,
                    profile.pauseMs, left.length()) >= 80) {
                emit(i, next.start);
                break;
            }
        }
    }

    private String context(int count) {
        String text = pending.get(count - 1).text;
        for (int i = count - 2; i >= Math.max(0, count - 8); i--) {
            String token = pending.get(i).text;
            text = token + (MultilingualSentenceSegmenter.joinDirectly(token, text) ? "" : " ") + text;
        }
        return text;
    }

    private int separator(String text) {
        return pending.isEmpty() || MultilingualSentenceSegmenter.joinDirectly(
                pending.get(pending.size() - 1).text, text) ? 0 : 1;
    }

    private int width() {
        if (english || vietnamese) return live ? 150 : 220;
        if (korean) return live ? 60 : 75;
        if (japanese) return live ? 48 : 60;
        return live ? 40 : 48;
    }

    private void addOptimized(String text, long start, long end) {
        if (!pending.isEmpty()) start = Math.max(start, pending.get(pending.size() - 1).start);
        else if (!cues.isEmpty()) start = Math.max(start, cues.get(cues.size() - 1).endMs);
        end = Math.max(start + 1, end);
        thresholdMs = vietnamese ? vietnameseRate.add(text, start, end)
                : english ? englishRate.add(start)
                : korean ? koreanRate.add(text, start, end)
                : japanese ? japaneseRate.add(text, start, end) : rate.add(text, start, end);
        chars += separator(text) + text.length();
        pending.add(new Word(text, start, end));
        if (pending.size() < 2) return;
        Word previous = pending.get(pending.size() - 2);
        if (chars > width() || (vietnamese && pending.size() > (live ? 32 : 45))
                || (english && pending.size() > (live ? 25 : 35))
                || end - pending.get(0).start > (live ? 8000 : (english || vietnamese) ? 15000 : chinese ? 10000 : 12000)
                || start - previous.end >= thresholdMs || live || vietnamese && pending.size() % 4 == 0 || pending.size() % (chinese ? 12 : 16) == 0
                || ChineseGrammarRules.END.indexOf(previous.text.charAt(previous.text.length() - 1)) >= 0) {
            drainOptimized(false);
        }
    }

    private void drainOptimized(boolean finish) {
        if (pending.isEmpty()) return;
        StringBuilder text = new StringBuilder(chars);
        int[] gaps = new int[chars + 1];
        java.util.Arrays.fill(gaps, -1);
        long[] times = new long[chars + 1];
        int[] index = new int[chars + 1];
        for (int i = 0; i < pending.size(); i++) {
            Word word = pending.get(i);
            if (i > 0) {
                Word last = pending.get(i - 1);
                if (word.start > last.start) {
                    long gap = Math.max(0, word.start - last.end);
                    gaps[text.length()] = !chinese
                            ? (gap >= 1200 ? 1200 : (int) Math.min(1199, gap * 550 / thresholdMs))
                            : (gap >= 1000 ? 1000 : (int) (gap * 500 / thresholdMs));
                }
                if (!MultilingualSentenceSegmenter.joinDirectly(last.text, word.text)) {
                    // Keep the cut before the separator, matching emit().
                    index[text.length()] = i;
                    times[text.length()] = word.start;
                    text.append(' ');
                }
            }
            index[text.length()] = i;
            times[text.length()] = word.start;
            text.append(word.text);
        }
        times[chars] = pending.get(pending.size() - 1).end;
        index[chars] = pending.size();
        int consumed = 0;
        List<Integer> cuts = vietnamese
                ? VietnameseSentenceSegmenter.plan(text.toString(), width(), times, gaps, live, false, slang, null)
                : english
                ? EnglishSentenceSegmenter.plan(text.toString(), width(), times, gaps, live, false, slang, null)
                : korean
                ? KoreanSentenceSegmenter.plan(text.toString(), width(), times, gaps, live, false, slang)
                : japanese
                ? JapaneseSentenceSegmenter.plan(text.toString(), width(), times, gaps, live, false, slang)
                : ChineseSentenceSegmenter.plan(text.toString(), width(), times, gaps, live, false, slang);
        for (int cut : cuts) {
            int count = index[cut] - consumed;
            if (count == pending.size()) break;
            Word next = pending.get(count);
            if (!finish && pending.size() - count < (vietnamese ? (live ? 4 : 5) : !chinese ? (live ? 8 : 16) : (live ? 6 : 12))
                    && times[text.length()] - next.start < (live ? 400 : chinese ? 1800 : 2000)
                    && (!chinese || gaps[cut] < 500 && text.length() - cut < 12)
                    && ChineseGrammarRules.END.indexOf(text.charAt(cut - 1)) < 0) break;
            emit(count, next.start);
            consumed += count;
        }
    }

    void finish() {
        if (chinese || japanese || korean || english || vietnamese) drainOptimized(true);
        if (!pending.isEmpty()) emit(pending.size(), Long.MAX_VALUE);
    }

    void addUntimed(String text, long end) {
        if (text.isEmpty()) return;
        finish();
        long start = Math.max(0, end - 4_000);
        if (!cues.isEmpty()) start = Math.max(start, cues.get(cues.size() - 1).endMs);
        // Preserve the recognizer's exact wording. Reading-view punctuation is display-only.
        long duration = Math.max(1, end - start);
        int previous = 0;
        long from = start;
        for (int cut : vietnamese ? VietnameseSentenceSegmenter.text(text, width(), null, false, slang)
                : english ? EnglishSentenceSegmenter.text(text, width(), null, false, slang)
                : korean ? KoreanSentenceSegmenter.text(text, width(), null, false, slang)
                : japanese ? JapaneseSentenceSegmenter.text(text, width(), null, false, slang)
                : chinese ? ChineseSentenceSegmenter.text(text, width(), null, false, slang)
                : MultilingualSentenceSegmenter.boundaries(text, profile, profile.chars, null, true)) {
            long to = start + duration * cut / text.length();
            if (to <= from || (to == start + duration && cut < text.length())) continue;
            String part = text.substring(previous, cut).trim();
            if (!part.isEmpty()) cues.add(TranscriptSentences.cue(from, to, part));
            previous = cut;
            from = to;
        }
    }

    private long score(Word word, String next, long nextStart) {
        long gap = Math.max(0, nextStart - word.end);
        return 1000L * SentenceBoundaryScorer.score(profile, word.text, next, gap,
                profile.pauseMs, chars) + gap;
    }

    private void emit(int count, long nextStart) {
        StringBuilder text = new StringBuilder();
        JSONArray wordStarts = new JSONArray();
        long start = pending.get(0).start;
        long end = start + 1;
        for (int i = 0; i < count; i++) {
            Word word = pending.get(i);
            if (i > 0 && !MultilingualSentenceSegmenter.joinDirectly(pending.get(i - 1).text, word.text)) {
                text.append(' ');
            }
            wordStarts.put(new JSONArray().put(text.length()).put(word.start));
            text.append(word.text);
            end = Math.max(end, word.end);
        }
        TranscriptCue cue = TranscriptSentences.cue(start, Math.min(end, nextStart), text.toString());
        cue.wordStarts = wordStarts;
        cues.add(cue);
        boolean spaced = count < pending.size() && !MultilingualSentenceSegmenter.joinDirectly(
                pending.get(count - 1).text, pending.get(count).text);
        pending.subList(0, count).clear();
        chars -= text.length() + (spaced ? 1 : 0);
    }
}
