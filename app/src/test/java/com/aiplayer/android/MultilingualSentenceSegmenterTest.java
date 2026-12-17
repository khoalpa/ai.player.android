package com.aiplayer.android;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

public class MultilingualSentenceSegmenterTest {
    @Test public void restoresQuestionOnlyForReadingAndPreservesUntimedText() {
        List<TranscriptCue> cues = new ArrayList<>();
        SpokenSentences s = new SpokenSentences(cues, "zh");
        s.addUntimed("我今天很累但是我还是想出去走走你要不要一起去", 5000);
        assertEquals(2, cues.size());
        assertEquals("你要不要一起去", cues.get(1).sourceText);
        assertEquals("你要不要一起去？", TranscriptSentences.rows(cues, "zh").get(1).text);
        assertEquals("你要不要一起去", cues.get(1).sourceText);
        assertEquals(cues.get(0).endMs, cues.get(1).startMs);
        assertEquals(5000, cues.get(1).endMs);
    }

    @Test public void looksAheadAcrossVoskTokensWithoutRewritingPublishedCues() {
        List<TranscriptCue> cues = new ArrayList<>();
        SpokenSentences sentences = new SpokenSentences(cues, "vi");
        int time = 0;
        for (String token : "tôi về rồi ngày mai chúng ta đi nhé".split(" ")) {
            sentences.add(token, time, time + 140);
            time += 160;
        }
        assertEquals(1, cues.size());
        TranscriptCue first = cues.get(0);
        sentences.finish();
        assertSame(first, cues.get(0));
        assertEquals("tôi về rồi", first.sourceText);
        assertEquals("ngày mai chúng ta đi nhé", cues.get(1).sourceText);
        assertEquals(480, cues.get(1).startMs);
        assertEquals(2, TranscriptSentences.rows(cues, "vi").size());
    }

    @Test public void keepsLongSpeechAndProtectedTokensIntact() {
        String text = "Tôi xin mời các bạn xem đường dẫn https://example.org/a?x=1.2 và "
                + "đọc kỹ nội dung thông báo trước khi quyết định tham dự.";
        String speech = SubtitleChunker.speech(text, "vi");
        assertTrue(speech.contains("\n"));
        assertTrue(speech.contains("https://example.org/a?x=1.2"));
        assertEquals(text, speech.replace('\n', ' '));
    }

    @Test public void supportsOtherScriptsAndSentencePunctuation() {
        for (String language : List.of("de", "ru", "fr", "th", "hi")) {
            String original = "สวัสดีครับ! Привет! Bonjour! Hallo! नमस्ते।";
            List<String> parts = split(language, original);
            assertEquals(5, parts.size());
            assertEquals(original, String.join(" ", parts));
        }
    }

    private static List<String> split(String tag, String input) {
        return TelegramSpeechText.sentences(input, Locale.forLanguageTag(tag), 500);
    }

    @Test public void respectsTitlesNumbersAndLinks() {
        assertEquals(List.of("Dr. Lee paid 3.14 at https://example.org/a?x=1.2.", "OK!"),
                split("en", "Dr. Lee paid 3.14 at https://example.org/a?x=1.2. OK!"));
        assertEquals(List.of("TS. An ở TP. HCM.", "Đúng vậy!"), split("vi", "TS. An ở TP. HCM. Đúng vậy!"));
    }

    @Test public void combinesGrammarAndNextPhrase() {
        assertEquals(List.of("今日はいい天気ですね", "一緒に行きませんか"), split("ja", "今日はいい天気ですね一緒に行きませんか"));
        assertEquals(List.of("我们走吧", "你要不要一起去"), split("zh", "我们走吧你要不要一起去"));
        assertEquals(List.of("Tôi về rồi", "ngày mai chúng ta đi nhé"), split("vi", "Tôi về rồi ngày mai chúng ta đi nhé"));
        assertEquals(List.of("좋아요", "저는 갑니다"), split("ko", "좋아요 저는 갑니다"));
        assertEquals(List.of("كيف حالك؟", "بخير."), split("ar", "كيف حالك؟ بخير."));
    }

    @Test public void keepsUnspacedTextAndEmojiIntact() {
        String source = "我今天打算去公园散步".repeat(12);
        List<String> chunks = split("zh", source);
        assertTrue(chunks.size() > 1);
        assertEquals(source, String.join("", chunks));
        assertTrue(chunks.stream().allMatch(s -> s.length() <= 32));
        assertEquals("😀😀", String.join("", TelegramSpeechText.sentences("😀😀", Locale.ROOT, 1)));
    }

    @Test public void adaptiveThresholdExpires() {
        AdaptivePauseDetector pauses = new AdaptivePauseDetector();
        int threshold = 0;
        for (int i = 1; i <= 12; i++) threshold = pauses.threshold(600, i * 160, i * 160 - 160, i * 160 - 20);
        assertTrue(threshold < 600);
        assertEquals(600, pauses.threshold(600, 35000, 1920, 2100));
    }

    @Test public void preservesChineseWordPositionsAndNonOverlappingTimes() {
        List<TranscriptCue> cues = new ArrayList<>();
        SpokenSentences s = new SpokenSentences(cues, "zh-CN");
        s.add("今天", 0, 240);
        s.add("很好", 250, 450);
        s.add("明天", 970, 1300);
        s.finish();
        assertEquals("今天很好", cues.get(0).sourceText);
        assertEquals(2, cues.get(0).wordStarts.optJSONArray(1).optInt(0));
        assertEquals(250, cues.get(0).wordStarts.optJSONArray(1).optLong(1));
        assertTrue(cues.get(0).endMs <= cues.get(1).startMs);
    }

    @Test public void subtitlePagingNeverRewritesTranslation() {
        TranscriptCue cue = new TranscriptCue(100, 6100, "原文");
        String full = "Mặc dù hôm nay trời mưa rất lớn, tôi vẫn quyết định đến gặp bạn như đã hẹn.";
        cue.setTranslation(full, TranscriptCue.TranslationOrigin.AUTOMATIC);
        assertEquals(full, cue.translatedSubtitle(100) + " " + cue.translatedSubtitle(6099));
        assertEquals(full, cue.targetText);
        cue.setTranslation("Khác", TranscriptCue.TranslationOrigin.MANUAL);
        assertEquals("Khác", cue.translatedSubtitle(500));
    }
}
