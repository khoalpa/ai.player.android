package com.aiplayer.android;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TranscriptImprovements {
    static final String NUMBER_ISSUE = "Kiểm tra số liệu";
    static final String REPEATED_WORD_ISSUE = "Nghe lại từ lặp";
    private static final Pattern NUMBER = Pattern.compile("\\p{Nd}+(?:[.,]\\p{Nd}+)*");
    private static final Pattern UNIT = Pattern.compile(
            "\\p{Nd}[\\p{Z}\\s\\u0085]*(km/h|m/s|km|cm|mm|kg|mg|ml|kwh|hz|m[²³]?|g|l|%)"
                    + "(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern REPEATED_WORD = Pattern.compile(
            "(?<![\\p{L}\\p{M}])([\\p{L}\\p{M}]{2,}) +\\1(?![\\p{L}\\p{M}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static final class Suggestion {
        final int index;
        final String before;
        final String after;
        final String issue;
        final boolean contentChanged;
        final boolean generatedTranslation;

        Suggestion(int index, String before, String after, String issue, boolean contentChanged) {
            this(index, before, after, issue, contentChanged, false);
        }

        Suggestion(int index, String before, String after, String issue, boolean contentChanged,
                   boolean generatedTranslation) {
            this.index = index;
            this.before = before;
            this.after = after;
            this.issue = issue;
            this.contentChanged = contentChanged;
            this.generatedTranslation = generatedTranslation;
        }
    }

    static List<Suggestion> scan(List<TranscriptCue> cues, boolean translation, String language,
                                 String rules, String glossary) {
        List<Suggestion> suggestions = new ArrayList<>();
        scan(cues, translation, language, rules, glossary, (index, skipped, suggestion) -> {
            if (suggestion != null) suggestions.add(suggestion);
        });
        return suggestions;
    }

    interface ScanProgress {
        default void checking(int index) {}
        void checked(int index, boolean skipped, Suggestion suggestion);
    }

    static boolean eligible(TranscriptCue cue, boolean translation) {
        return translation ? cue.hasTranslation() && cue.translationOrigin == TranscriptCue.TranslationOrigin.AUTOMATIC
                : !cue.sourceEdited && !cue.sourceText.trim().isEmpty();
    }

    static void scan(List<TranscriptCue> cues, boolean translation, String language,
                     String rules, String glossary, ScanProgress progress) {
        List<String> replacements = new ArrayList<>();
        Pattern corrections = correctionPattern(rules, language, replacements);
        for (int i = 0; i < cues.size() && !Thread.currentThread().isInterrupted(); i++) {
            progress.checking(i);
            TranscriptCue cue = cues.get(i);
            if (!eligible(cue, translation)) {
                progress.checked(i, true, null);
                continue;
            }
            String before = translation ? cue.targetText : cue.sourceText;
            String normalized = normalize(before, language);
            String after = corrections == null ? normalized : replace(normalized, corrections, replacements);
            String issue = translation ? translationIssue(cue, language, glossary) : sourceIssue(before, after, language);
            Suggestion suggestion = !before.equals(after) || !issue.isEmpty()
                    ? new Suggestion(i, before, after, issue, !normalized.equals(after)) : null;
            progress.checked(i, false, suggestion);
        }
    }

    private static String sourceIssue(String before, String after, String language) {
        if (hasUnknownCharacter(before)) return "Nghe lại đoạn có ký tự không nhận dạng được";
        if (REPEATED_WORD.matcher("zh".equals(language) ? before : after).find()) return REPEATED_WORD_ISSUE;
        return "";
    }

    private static boolean hasUnknownCharacter(String text) {
        return text.indexOf('\uFFFD') >= 0 || text.indexOf('\u2047') >= 0;
    }

    private static String normalize(String text, String language) {
        if ("zh".equals(language)) return ChineseTranslationInput.normalize(text);
        String result = text.replaceAll("[\\p{Zs}\\t]+", " ").trim();
        if (!"vi".equals(language) && !"en".equals(language)) return result;
        result = result.replaceAll(" +([,.;!?])", "$1");
        if (result.isEmpty()) return result;
        int first = result.codePointAt(0);
        return new String(Character.toChars(Character.toTitleCase(first)))
                + result.substring(Character.charCount(first));
    }

    static String improveText(String text, String language, String rules) {
        String normalized = normalize(text, language);
        List<String> replacements = new ArrayList<>();
        Pattern corrections = correctionPattern(rules, language, replacements);
        return corrections == null ? normalized : replace(normalized, corrections, replacements);
    }

    static org.json.JSONArray remapWordStarts(org.json.JSONArray words, String before, String after,
                                               boolean contentChanged) {
        if (contentChanged) return null;
        int[] offsets = new int[before.length()];
        int position = 0;
        for (int i = 0; i < before.length(); i++) {
            char ch = before.charAt(i);
            if (Character.isWhitespace(ch) || Character.isSpaceChar(ch)) continue;
            while (position < after.length() && (Character.isWhitespace(after.charAt(position))
                    || Character.isSpaceChar(after.charAt(position)))) position++;
            if (position == after.length()
                    || Character.toLowerCase(ch) != Character.toLowerCase(after.charAt(position))) return null;
            offsets[i] = position++;
        }
        org.json.JSONArray remapped = new org.json.JSONArray();
        for (int i = 0; i < words.length(); i++) {
            org.json.JSONArray word = words.optJSONArray(i);
            if (word == null) continue;
            int offset = word.optInt(0, -1);
            if (offset < 0 || offset >= offsets.length) continue;
            remapped.put(new org.json.JSONArray().put(offsets[offset]).put(word.optLong(1)));
        }
        return remapped;
    }

    private static Pattern correctionPattern(String rules, String language, List<String> replacements) {
        List<String> terms = new ArrayList<>();
        for (String line : rules.split("\\r?\\n")) {
            int separator = line.indexOf('=');
            if (separator < 0) continue;
            String term = line.substring(0, separator).trim();
            String replacement = line.substring(separator + 1).trim();
            if (term.isEmpty() || replacement.isEmpty()) continue;
            terms.add(Pattern.quote(term));
            replacements.add(replacement);
        }
        if (terms.isEmpty()) return null;
        String boundary = "[\\p{L}\\p{M}\\p{N}_]";
        String pattern = "(" + String.join(")|(", terms) + ")";
        if (!"ja".equals(language) && !"zh".equals(language)) {
            pattern = "(?<!" + boundary + ")(?:" + pattern + ")(?!" + boundary + ")";
        }
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private static String replace(String text, Pattern corrections, List<String> replacements) {
        Matcher matcher = corrections.matcher(text);
        StringBuffer result = new StringBuffer();
        while (matcher.find()) {
            int group = 1;
            while (matcher.group(group) == null) group++;
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacements.get(group - 1)));
        }
        return matcher.appendTail(result).toString();
    }

    static String translationIssue(TranscriptCue cue, String language, String glossary) {
        List<String> issues = new ArrayList<>();
        if (cue.translationNeedsReview) issues.add("Bản dịch đã được đánh dấu cần xem lại");
        boolean unknown = hasUnknownCharacter(cue.targetText);
        if (unknown) {
            issues.add("Có ký tự không nhận dạng được");
        }
        if (!matches(NUMBER, cue.sourceText, 0).equals(matches(NUMBER, cue.targetText, 0))) {
            issues.add(NUMBER_ISSUE);
        }
        if (!matches(UNIT, cue.sourceText, 1).equals(matches(UNIT, cue.targetText, 1))) {
            issues.add("Kiểm tra đơn vị");
        }
        if (!unknown && "vi".equals(language)
                && !VietnameseTranslationQuality.accepts(cue.sourceText, cue.targetText, glossary)) {
            issues.add("Có thể còn sót chữ nguồn");
        }
        return String.join(" · ", issues);
    }

    static boolean changesNumbersOrUnits(String before, String after) {
        return !matches(NUMBER, before, 0).equals(matches(NUMBER, after, 0))
                || !matches(UNIT, before, 1).equals(matches(UNIT, after, 1));
    }

    private static List<String> matches(Pattern pattern, String text, int group) {
        List<String> results = new ArrayList<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            results.add(matcher.group(group).toLowerCase(java.util.Locale.ROOT).replace(',', '.'));
        }
        Collections.sort(results);
        return results;
    }

    private TranscriptImprovements() {}
}
