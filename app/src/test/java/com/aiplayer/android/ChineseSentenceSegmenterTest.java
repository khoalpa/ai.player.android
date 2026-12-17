package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

public class ChineseSentenceSegmenterTest {
    @Test public void detectsTurnsWithoutFinalParticles() {
        for (String[] pair : new String[][]{{"你今天几点下班","我六点下班"},{"我们明天去哪儿","我还没想好"},
                {"這個多少錢","我幫你查一下"},{"我们一起回家好不好","当然可以"}}) {
            assertEquals(List.of(pair), TelegramSpeechText.sentences(pair[0] + pair[1], Locale.CHINESE, 4000));
        }
    }

    @Test public void avoidsFalseBreaksInCompoundAndReportedSpeech() {
        for (String s : List.of("因为下雨所以我没出门","如果明天晴天我们就出发","他不但会唱歌而且会跳舞",
                "只要你愿意我们就可以走","即使下雨我也要去","他一边说一边笑","越来越好","不是今天而是明天",
                "與其等下去不如現在就走","除了学习以外他还喜欢画画","既然你来了那么我们走吧",
                "我不知道你要不要一起去","他问你是不是生病了","我吃了一个苹果","我想知道他什么时候回来")) {
            assertEquals(List.of(s), TelegramSpeechText.sentences(s, Locale.CHINESE, 4000));
        }
    }

    @Test public void dialogueAndIndirectQuestions() {
        assertEquals(List.of("你今天晚上有时间吗？", "有啊，怎么了？", "我想请你吃饭。", "好啊，几点？"),
                ChineseTranslationInput.sentences("你今天晚上有时间吗有啊怎么了我想请你吃饭好啊几点"));
        assertEquals(List.of("我不知道他为什么这样做。"), ChineseTranslationInput.sentences("我不知道他为什么这样做"));
        assertEquals(List.of("我吃了一个苹果，然后去上班了。"), ChineseTranslationInput.sentences("我吃了一个苹果然后去上班了"));
        assertEquals(List.of("虽然今天下雨，但是我还是决定去见你。"), ChineseTranslationInput.sentences("虽然今天下雨但是我还是决定去见你"));
        assertEquals("太好了！", ChinesePunctuationRestorer.restore("太好了"));
        assertEquals("你好！", ChinesePunctuationRestorer.restore("你好！"));
    }

    @Test public void protectsPhrasesAndLiteralDictionaryForms() {
        SlangNormalizer slang = new SlangNormalizer(List.of(new SlangNormalizer.Entry(
                "新词测试", "示例", false, false, List.of(), List.of())));
        for (String word : List.of("笑死我了", "不可思議", "二零二六年十二月十七日", "三百万元", "百分之五十",
                "2026-12-17", "https://example.org/a?x=1.2", "3.14", "新词测试", "北京大学")) {
            ChinesePhraseProtector ranges = new ChinesePhraseProtector(word, slang);
            for (int i = 1; i < word.length(); i++) assertTrue(word + i, ranges.blocked(i));
        }
    }

    @Test public void timedWordsRemainIntactAndPublishedCuesStayStable() {
        for (boolean live : new boolean[]{true, false}) {
            List<TranscriptCue> cues = new ArrayList<>();
            SpokenSentences spoken = new SpokenSentences(cues, "zh-CN", live, null);
            int time = 0;
            StringBuilder original = new StringBuilder();
            for (String token : List.of("虽然","今天","下雨","但是","我们","还是","去","上班","。","你","要","一起","去","吗","好啊")) {
                if (token.equals("但是")) time += 550;
                spoken.add(token,time,time + 180);
                time += 200;
                original.append(token);
            }
            assertFalse(cues.isEmpty());
            TranscriptCue first = cues.get(0);
            spoken.finish();
            assertSame(first, cues.get(0));
            assertEquals("虽然今天下雨但是我们还是去上班。", first.sourceText);
            StringBuilder actual = new StringBuilder();
            long end = 0;
            for (TranscriptCue cue : cues) {
                assertTrue(cue.startMs >= end && cue.endMs > cue.startMs);
                end = cue.endMs;
                actual.append(cue.sourceText);
                assertEquals(cue.startMs, cue.wordStarts.optJSONArray(0).optLong(1));
            }
            assertEquals(original.toString(), actual.toString());
        }
    }

    @Test public void rateAndPages() {
        ChineseSpeechRate rate = new ChineseSpeechRate();
        int value = 0;
        for (int i = 0; i < 20; i++) value = rate.add("快", i * 100, i * 100 + 100);
        assertEquals(300, value);
        assertEquals(500, rate.add("慢", 40000, 40400));
        String text = "虽然今天下雨但是我还是决定去见你我们在车站见面好不好";
        SubtitleChunker pages = new SubtitleChunker(text);
        assertEquals(text, pages.page(0, 5000) + pages.page(4999, 5000));
        assertTrue(pages.page(0, 5000).length() <= 20);
    }

    // Synthetic regression set. Each question/answer combination has one labeled boundary.
    @Test public void threeHundredSyntheticDialoguePairs() {
        String[] questions = {"今天有空吗","你吃饭了吗","我们可以出发了吗","你要一起去吗","你喜欢这本书吗",
                "今晚可以打电话吗","你能听见我说话吗","你有时间吗","你明天来吗","你还记得我吗",
                "你今天上班吗","你最近好吗","我们能见面吗","你需要帮忙吗","你準備好了嗎",
                "你聽得見嗎","你會開車嗎","可以問你一個問題嗎","你想去旅行嗎","你願意嗎"};
        String[] answers = {"当然可以","没问题","好啊","有啊","我不知道","我觉得可以","我再想想","不行",
                "等一下","好的","现在不行","當然可以","沒問題","我還沒決定","我需要想一想"};
        int predicted = 0, correct = 0;
        for (String q : questions) for (String a : answers) {
            List<String> parts = TelegramSpeechText.sentences(q + a, Locale.CHINESE, 4000);
            assertEquals(q + a, String.join("", parts));
            predicted += parts.size() - 1;
            if (parts.get(0).equals(q)) correct++;
        }
        double f1 = 2.0 * correct / (300 + predicted);
        System.out.println("Synthetic zh boundaries: correct=" + correct + " predicted=" + predicted + " F1=" + f1);
        assertTrue(f1 >= .92);
    }
}
