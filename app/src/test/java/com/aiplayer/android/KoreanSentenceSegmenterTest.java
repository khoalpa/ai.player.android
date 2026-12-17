package com.aiplayer.android;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.Test;
import static org.junit.Assert.*;

public class KoreanSentenceSegmenterTest {
    @Test public void keepsNegativesAndOriginalTextAcrossRandomPauses() {
        java.util.Random random = new java.util.Random(972);
        List<String> words = List.of("저는","안","가요","오늘은","못","갑니다","그러면","같이","영화","보러","갈까요","좋아요");
        for (int sample=0;sample<400;sample++) {
            List<TranscriptCue> cues = new ArrayList<>();
            SpokenSentences stream = new SpokenSentences(cues,"ko",sample%2==0,null);
            long time=0;
            for (String word : words) {
                time+=random.nextInt(1500);
                stream.add(word,time,time+180);
                time+=180;
            }
            stream.finish();
            List<String> parts = new ArrayList<>();
            long last=0;
            for (TranscriptCue cue : cues) {
                assertTrue(cue.startMs>=last && cue.startMs<cue.endMs);
                assertFalse(cue.sourceText.endsWith("안") || cue.sourceText.endsWith("못"));
                parts.add(cue.sourceText);
                last=cue.endMs;
            }
            assertEquals(String.join(" ",words),String.join(" ",parts));
        }
    }

    private static List<String> split(String s) {
        return TelegramSpeechText.sentences(s, Locale.KOREA, 4000);
    }

    @Test public void hangulAndFormalEndings() {
        for (String s : List.of("갑니다","합니다","먹습니다","학생입니다","가겠습니다","감사합니다")) {
            assertTrue(KoreanHangul.formalStem(s.charAt(s.length() - 3)));
            assertEquals(s + ".", KoreanPunctuationRestorer.restore(s,false));
        }
        assertEquals(0, KoreanHangul.finalIndex('가'));
        assertEquals(-1, KoreanHangul.finalIndex('A'));
        assertEquals("괜찮습니까?", KoreanPunctuationRestorer.restore("괜찮습니까",false));
        assertEquals("바쁘니까", KoreanPunctuationRestorer.restore("바쁘니까",false));
        assertEquals("어디에 가세요?", KoreanPunctuationRestorer.restore("어디에 가세요",false));
        assertEquals("대박!", KoreanPunctuationRestorer.restore("대박",false));
    }

    @Test public void dialogueAndTranslation() {
        String raw = "오늘 저녁에 시간 있어요 네 있어요 왜요 같이 영화 보러 갈까요 좋아요 몇 시에 만날까요";
        assertEquals(List.of("오늘 저녁에 시간 있어요","네 있어요","왜요","같이 영화 보러 갈까요","좋아요","몇 시에 만날까요"), split(raw));
        assertEquals(List.of("오늘 저녁에 시간 있어요?", "네, 있어요.", "왜요?", "같이 영화 보러 갈까요?", "좋아요.", "몇 시에 만날까요?"),
                KoreanTranslationInput.sentences(raw,null));
        assertEquals(List.of("어제 친구를 만났어요. 아주 행복했어요."), KoreanTranslationInput.sentences("어제 친구를 만났어요 아주 행복했어요",null));
        assertEquals(2, KoreanTranslationInput.sentences("어제 친구를 만났어요.\n아주 행복했어요.",null).size());
        assertEquals(List.of("안녕하세요!", "잘 지냈어요?"),split("안녕하세요!잘 지냈어요?"));
    }

    @Test public void negationAndIndirectQuestions() {
        for (String s : List.of("나는 당신을 사랑하지 않는 게 아니에요","그가 어디에 갔는지 모르겠어요",
                "왜 그러냐고 물어봤어요","내일 일찍 일어나야 하기 때문에 오늘은 일찍 잘 거예요",
                "오늘은 바쁘지만 내일은 시간이 있어요","시간이 없으니까 내일 만나요","절대로 포기하지 마세요",
                "저는 한국어를 말할 수 없습니다","지금 밥을 먹고 있어요","갈 수 없다고 생각해요",
                "비가 와도 갈 거예요","저는 한국에 가 본 적이 없어요","아니라고 생각합니다")) {
            assertEquals(s,List.of(s),split(s));
        }
        assertEquals("그가 어디에 갔는지 모르겠어요.", KoreanPunctuationRestorer.restore("그가 어디에 갔는지 모르겠어요",false));
        assertEquals("오늘은 바쁘지만, 내일은 시간이 있어요.",KoreanPunctuationRestorer.restore("오늘은 바쁘지만 내일은 시간이 있어요",false));
    }

    @Test public void originalOffsetsAndSpacing() {
        String raw = "오늘 은 날씨 가 좋아 요";
        assertEquals("오늘은 날씨가 좋아요.",KoreanPunctuationRestorer.restore(raw,false));
        assertEquals(List.of("오늘은날씨가좋아요","저는갑니다"),split("오늘은날씨가좋아요저는갑니다"));
        TranscriptCue cue = new TranscriptCue(0,5000,raw+" 저는 갑니다");
        cue.wordStarts = new org.json.JSONArray().put(new org.json.JSONArray().put(0).put(0))
                .put(new org.json.JSONArray().put(raw.length()+1).put(3100));
        List<TranscriptSentences.Row> rows = TranscriptSentences.rows(List.of(cue),"ko-KR");
        assertEquals(2,rows.size());
        assertEquals(3100,rows.get(1).startMs);
        assertEquals(raw+" 저는 갑니다",cue.sourceText);
    }

    @Test public void protectedSpansAndSlang() {
        SlangNormalizer slang = new SlangNormalizer(List.of(new SlangNormalizer.Entry("신조어 테스트","예시",true,false,List.of(),List.of())));
        for (String s : List.of("김민수 씨","선생님","강남역","서울특별시","오후 세 시 반","2026년 12월 17일",
                "15,000원","삼만 원","한 시간","AI 모델","YouTube 영상","스마트폰","신조어 테스트","ㅋㅋㅋ",
                "하지 못했습니다","할 수 없다","뿐만 아니라","https://example.org/a?x=1.2","1.25")) {
            KoreanPhraseProtector ranges = new KoreanPhraseProtector(s,new KoreanSpacingNormalizer(s),slang);
            for (int i=1;i<s.length();i++) assertTrue(s+" "+i,ranges.blocked(i));
        }
    }

    @Test public void timedCuesProtectNegationEvenDuringSilence() {
        for (boolean live : new boolean[]{true,false}) {
            List<TranscriptCue> cues = new ArrayList<>();
            SpokenSentences stream = new SpokenSentences(cues,"ko",live,null);
            int time = 100;
            for (String token : List.of("저는","가지","않았습니다","오늘은","집에","있어요","내일","만나요")) {
                if ("않았습니다".equals(token)) time+=1250;
                if ("오늘은".equals(token) || "내일".equals(token)) time+=800;
                stream.add(token,time,time+180);
                time+=200;
            }
            stream.finish();
            assertEquals(3,cues.size());
            assertEquals("저는 가지 않았습니다",cues.get(0).sourceText);
            assertEquals(1750,cues.get(0).wordStarts.optJSONArray(2).optLong(1));
            assertEquals("오늘은 집에 있어요",cues.get(1).sourceText);
            assertEquals("내일 만나요",cues.get(2).sourceText);
            assertTrue(cues.get(0).endMs<=cues.get(1).startMs && cues.get(1).endMs<=cues.get(2).startMs);
        }
    }

    @Test public void rateAndDisplay() {
        KoreanSpeechRate rate = new KoreanSpeechRate();
        int value=0;
        for (int i=0;i<20;i++) value=rate.add("한글",i*200,i*200+180);
        assertEquals(300,value);
        assertEquals(550,rate.add("집",40000,40200));
        String text="내일 아침 일찍 일어나야 하기 때문에 오늘은 조금 일찍 잘 거예요";
        SubtitleChunker pages = new SubtitleChunker(text);
        assertEquals(text,pages.page(0,5000)+" "+pages.page(4999,5000));
        assertTrue(pages.page(0,5000).length()<=30);
        assertTrue(SubtitleChunker.speech("어디에 가세요","ko").endsWith("?"));
    }

    @Test public void syntheticCorpus() {
        String[] first={"저는 내일 갑니다","지금 시작합니다","오늘은 쉽니다","같이 가실까요","어디에 가세요",
                "몇 시에 만날까요","다음에 만나요","이제 괜찮아요","오늘은 바빠요","오늘 저녁에 시간 있어요",
                "어제 만났어요","한국어를 공부해요","처음 뵙겠습니다","정말 좋네요","그건 아니에요",
                "안녕하십니까","무슨 일인가요","지금 출발할까요","문을 닫아 주세요","커피 마실까요",
                "정말 감사합니다","내일 만납시다","다시 연락할게요","다음 역입니다","비가 오나요"};
        String[] second={"네 알겠습니다","응 그래","아니요","그래요","맞아요","정말 좋아요","진짜요","잠깐만요","죄송합니다","감사합니다",
                "근데 어디예요","좋아요","그러면 내일 만나요","왜요","저는 집에 있어요","우리 같이 가요","어디에 가세요",
                "몇 시에 만날까요","지금 출발해요","오늘은 쉬어요"};
        int predicted=0,correct=0, labels=0;
        for (String a:first) for (String b:second) {
            List<String> parts=split(a+" "+b);
            assertEquals(a+" "+b,String.join(" ",parts));
            labels++;
            predicted+=parts.size()-1;
            int offset=0;
            for (String part:parts) {
                offset+=part.length();
                if (offset==a.length()) correct++;
                offset++;
            }
        }
        double f1=2.0*correct/(labels+predicted);
        System.out.println("Korean synthetic: labels="+labels+" correct="+correct+" predicted="+predicted+" F1="+f1);
        assertTrue(f1>=.92);
    }

    @Test public void spacingVariants() {
        String[] first={"지금 갑니다","밥을 먹습니다","이제 좋아요","시간 있어요","같이 갈까요","정말 그래요","처음 뵙겠습니다","감사합니다","내일 만나요","오늘 쉽니다"};
        for (String a:first) for (String b:List.of("저는 갑니다","오늘 만나요","왜요","네 좋아요","지금 가요")) {
            String compact=a.replace(" ",""), reply=b.replace(" ","");
            assertEquals(List.of(compact,reply),split(compact+reply));
            String spaced=a.substring(0,a.length()-1)+" "+a.substring(a.length()-1);
            assertEquals(List.of(spaced,b),split(spaced+" "+b));
        }
    }
}
