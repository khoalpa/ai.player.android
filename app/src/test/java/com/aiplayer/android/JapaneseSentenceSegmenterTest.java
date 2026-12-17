package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

public class JapaneseSentenceSegmenterTest {
    @Test public void preservesLongVowelsAndVerbPrefixes() {
        List<TranscriptCue> cues = new ArrayList<>();
        SpokenSentences stream = new SpokenSentences(cues,"ja",true,null);
        stream.add("コーヒー",0,400);
        stream.add("を",410,510);
        stream.add("飲みます",520,1100);
        stream.finish();
        assertEquals("コーヒーを飲みます",cues.get(0).sourceText);
        assertEquals(4, cues.get(0).wordStarts.optJSONArray(1).optInt(0));
        assertEquals("はいります。",JapanesePunctuationRestorer.restore("はいります"));
    }

    private static List<String> split(String s) {
        return TelegramSpeechText.sentences(s, Locale.JAPAN, 4000);
    }

    @Test public void preservesNegationAndSubordinateClauses() {
        for (String s : List.of("今日は忙しいですが明日は時間があります","明日早く起きなければならないので今日はもう寝ます",
                "行きたいわけではありません","彼がどこに行ったか分かりません","行けるかどうか分からない",
                "明日は雨が降るかもしれない","明日は行きませんでした","一緒に行こうと思っている",
                "それは本当ですかと聞いた","仕事をしながら音楽を聞いています","これは本じゃないですか",
                "それは違うということです","寝なくてはいけない","食べてはいけない","会えてよかったです")) {
            assertEquals(s, List.of(s), split(s));
        }
        assertEquals("今日は忙しいですが、明日は時間があります。", JapanesePunctuationRestorer.restore("今日は忙しいですが明日は時間があります"));
        assertEquals("彼がどこに行ったか分かりません。", JapanesePunctuationRestorer.restore("彼がどこに行ったか分かりません"));
        assertEquals("どこに行きますか？", JapanesePunctuationRestorer.restore("どこに行きますか"));
        assertEquals("すげえ！", JapanesePunctuationRestorer.restore("すげえ"));
    }

    @Test public void separatesDialogueAndGroupsOnlyLinkedStatements() {
        String s = "明日時間ありますかはいありますよじゃあ一緒に映画を見に行きませんかいいですね何時ですか";
        assertEquals(List.of("明日時間ありますか","はいありますよ","じゃあ一緒に映画を見に行きませんか","いいですね","何時ですか"), split(s));
        assertEquals(List.of("明日時間ありますか？","はい、ありますよ。","じゃあ、一緒に映画を見に行きませんか？","いいですね。","何時ですか？"),
                JapaneseTranslationInput.sentences(s, null));
        assertEquals(List.of("昨日田中さんに会いました。とても元気そうでした。"),
                JapaneseTranslationInput.sentences("昨日 田中 さん に 会いました とても 元気 そう でした", null));
        assertEquals(2, JapaneseTranslationInput.sentences("昨日会いました。\nとても元気でした。", null).size());
        assertEquals(List.of("「もう帰ります。」","明日は休みです。"), split("「もう帰ります。」明日は休みです。"));
    }

    @Test public void protectsNamesAmountsAndSlang() {
        SlangNormalizer slang = new SlangNormalizer(List.of(new SlangNormalizer.Entry("それな","同意",false,false,List.of(),List.of())));
        for (String word : List.of("田中さん","佐藤君","山田先生","新宿駅","コンピューター","AIモデル","YouTube動画","iPhone17",
                "二時間半","2026年12月17日","午後三時半","1,500円","三万円","お疲れ様です","よろしくお願いします",
                "それな","マジで","なければならない","わけではありません","ませんでした","https://example.org/a?x=1.5")) {
            JapanesePhraseProtector ranges = new JapanesePhraseProtector(word, slang);
            for (int i = 1; i < word.length(); i++) assertTrue(word + i, ranges.blocked(i));
        }
    }

    @Test public void preservesWordTimingsAcrossPausesAndLookahead() {
        for (boolean live : new boolean[]{true,false}) {
            List<TranscriptCue> cues = new ArrayList<>();
            SpokenSentences stream = new SpokenSentences(cues,"ja-JP", live,null);
            int time = 100;
            for (String token : List.of("食べ","ませ","ん","でし","た","。","今日","は","休み","です","。","明日","は","行き","ます")) {
                if ("でし".equals(token)) time += 950;
                stream.add(token,time,time+180);
                time += 200;
            }
            assertFalse(cues.isEmpty());
            TranscriptCue first = cues.get(0);
            stream.finish();
            assertSame(first,cues.get(0));
            assertEquals(3,cues.size());
            assertEquals("食べませんでした。",first.sourceText);
            assertEquals(1650,first.wordStarts.optJSONArray(3).optLong(1));
            assertTrue(first.endMs <= cues.get(1).startMs);
            assertEquals("明日は行きます",cues.get(2).sourceText);
        }
    }

    @Test public void pagesSpeechAndRate() {
        String text = "今日は忙しいですが明日は時間があります一緒に映画を見に行きませんか";
        SubtitleChunker pages = new SubtitleChunker(text);
        assertEquals(text,pages.page(0,5000)+pages.page(4999,5000));
        assertTrue(pages.page(0,5000).length() <= 24);
        assertTrue(SubtitleChunker.speech(text,"ja").endsWith("？"));
        JapaneseSpeechRate rate = new JapaneseSpeechRate();
        int threshold = 0;
        for (int i=0; i<20; i++) threshold=rate.add("東京",i*200,i*200+180);
        assertEquals(300,threshold);
        assertEquals(550,rate.add("きゃ",45000,45200));
    }

    @Test public void syntheticBoundaries() {
        String[] first = {"明日は休みです","仕事が終わりました","もう食べましたか","明日行きませんか","何時ですか",
                "今日はいい天気ですね","昨日は行きませんでした","よろしいでしょうか","大丈夫ですよ","これは何ですか",
                "田中さんを知っていますか","少し待ってください","行きたいわけではありません","駅に着きました","彼は来ません",
                "そうですね","一緒に行きましょう","お疲れ様です","もう帰ります","映画を見ましたか",
                "今は忙しいです","今日は雨でした","何があったのですか","どこに行きますか","時間はありますか"};
        String[] second = {"はい大丈夫です","いいえ違います","そうですね","なるほど","じゃあ行こう","もちろんです",
                "本当ですか","ところで明日は","さて始めます","すみません","ありがとうございます","明日は休みです",
                "いいですね","それではまた","私は帰ります","次に進みます","ごめん","一緒に行こう","うん分かった","えっ本当に"};
        int predicted = 0, correct = 0;
        for (String a : first) for (String b : second) {
            List<String> parts = split(a+b);
            assertEquals(a+b,String.join("",parts));
            predicted += parts.size()-1;
            int offset = 0;
            for (String part : parts) {
                offset += part.length();
                if (offset == a.length()) correct++;
            }
        }
        double f1 = 2.0 * correct / (500+predicted);
        System.out.println("Synthetic ja: correct="+correct+" predicted="+predicted+" F1="+f1);
        assertTrue(f1 >= .92);
    }
}
