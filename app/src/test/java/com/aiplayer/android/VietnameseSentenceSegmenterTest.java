package com.aiplayer.android;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class VietnameseSentenceSegmenterTest {
    private static List<Integer> cuts(String s) {
        return VietnameseSentenceSegmenter.text(s, 220, null, false, null);
    }

    @Test public void dialogue() {
        String s = "bữa nay em có đi làm hông dạ có chừng nào anh qua";
        assertEquals(List.of("Bữa nay em có đi làm hông?", "Dạ có.", "Chừng nào anh qua?"),
                VietnameseTranslationInput.sentences(s, null));
        assertEquals("Hom nay ban co di lam khong?", VietnamesePunctuationRestorer.restore("hom nay ban co di lam khong"));
        assertEquals("Tôi không đi đâu.", VietnamesePunctuationRestorer.restore("tôi không đi đâu"));
        assertEquals("Nếu trời mưa, thì tôi sẽ ở nhà.", VietnamesePunctuationRestorer.restore("nếu trời mưa thì tôi sẽ ở nhà"));
        for (String sentence : List.of("tôi ăn cơm rồi đi làm", "tôi biết anh có thể làm được",
                "vì hôm nay trời mưa nên tôi phải ở nhà", "tôi không muốn đi đâu cả",
                "tại sao anh có mặt ở đây", "hôm nay trời rất đẹp nhưng tôi phải đi làm")) {
            assertEquals(sentence, List.of(sentence.length()), cuts(sentence));
        }
    }

    @Test public void syntheticBoundaries() {
        int found = 0, predicted = 0, labels = 0;
        for (String who : List.of("anh","chị","bạn","em","cậu","cháu","chú","con","cô","mọi người")) {
            for (String action : List.of("đi làm","về nhà","đọc sách","xem phim","nghỉ ngơi")) {
                for (String reply : List.of("dạ có","vâng","ừ","dạ được","đúng rồi","đúng vậy","ừm","dạ","đâu có","phải rồi",
                        "ngày mai","hôm nay","bây giờ","sáng mai","chiều mai","tối nay","bữa nay","hôm ni","tiếp theo","vậy thì")) {
                    boolean answer = labels % 20 < 10;
                    String left = who + (answer ? " có " : " đã ") + action + (answer ? " không" : " rồi");
                    String raw = left + " " + reply + (answer ? "" : " trời sẽ đẹp");
                    List<Integer> ends = cuts(raw);
                    predicted += ends.size()-1;
                    if (ends.contains(left.length())) found++;
                    labels++;
                }
            }
        }
        double f1 = 2.0 * found / (labels + predicted);
        System.out.println("Vietnamese synthetic labels="+labels+" correct="+found+" predicted="+predicted+" F1="+f1);
        assertTrue(f1 >= 0.92);
    }

    @Test public void questionsAndNegation() {
        for (String person : List.of("anh","chị","bạn","em","cậu","cháu","chú","con","cô","mọi người")) {
            for (String action : List.of("đi làm","về nhà","đọc sách","xem phim","nghỉ ngơi","học bài","ăn cơm","đi chơi","mua vé","lên xe")) {
                String question = person+" có "+action+" không";
                assertTrue(question,VietnameseQuestionDetector.question(question));
                assertFalse(VietnameseQuestionDetector.question("tôi không biết "+question));
                assertFalse(VietnameseQuestionDetector.question(person+" không thể "+action));
            }
        }
    }

    @Test public void regional() {
        for (String person : List.of("anh","chị","em","bạn","cậu")) {
            for (String action : List.of("đi làm","đi chơi","uống trà","đọc sách","ăn cơm")) {
                for (String form : List.of("hông","hem","khum","hổng","ko","không")) {
                    assertTrue(VietnameseQuestionDetector.question(person+" có "+action+" "+form));
                }
            }
        }
        assertTrue(VietnameseQuestionDetector.question("răng rứa"));
        assertTrue(VietnameseQuestionDetector.question("anh đi mô"));
    }

    @Test public void protectedEntities() {
        for (int i=10; i<30; i++) {
            for (String span : List.of("TS. Nguyễn Văn An","PGS.TS. Trần Thị Mai","TP. Hồ Chí Minh",
                    "0901 123 4"+i, i+" triệu đồng",i+" kg",i+" phần trăm",i+" giờ "+i+" phút",
                    "một trăm triệu đồng","Hà Nội")) {
                VietnamesePhraseProtector p = new VietnamesePhraseProtector(span,null);
                for (int j=0; j<span.length(); j++) if (span.charAt(j)==' ') {
                    assertTrue(span+" "+j, p.blocked(j,span.substring(0,j)));
                }
            }
        }
    }

    @Test public void originalOffsets() {
        for (int i=1; i<=100; i++) {
            String first = Normalizer.normalize("tôi về rồi",Normalizer.Form.NFD);
            String s = first+"\t"+" ".repeat(i)+"ngày mai chúng ta đi nhé";
            assertEquals(List.of(first.length(),s.length()),cuts(s));
        }
    }

    @Test public void presentationAndTiming() throws Exception {
        String text = "chúng ta cùng nhau tìm hiểu về những điều thú vị trong cuộc sống của người dân ở thành phố này";
        SubtitleChunker pages = new SubtitleChunker(text, false, true);
        String first = pages.page(0, 5000);
        assertTrue(first.length() <= 64 && first.length() >= 36);
        org.json.JSONArray words = new org.json.JSONArray("[[0,1000],["+(first.length()+1)+",4500]]");
        assertEquals(first,pages.page(3499,5000,words,1000));
        assertNotEquals(first,pages.page(3500,5000,words,1000));
        String relaxed = SubtitleChunker.speech(text,"vi-VN",10000);
        assertTrue(relaxed.contains(",\n"));
        assertEquals(relaxed.replace(",\n"," "),SubtitleChunker.speech(text,"vi",1500));
        VietnameseSpeechRate rate = new VietnameseSpeechRate();
        for (int i=0;i<20;i++) rate.add("từ",100*i,100*i+100);
        assertEquals(300,rate.add("đây",2000,2100));
        assertEquals(550,rate.add("đây",35000,35400));
    }

    @Test public void dictionaryAndStreaming() {
        System.out.println("Vietnamese dictionary="+VietnameseWordSegmenter.COUNT);
        assertTrue(VietnameseWordSegmenter.COUNT >= 5000);
        for (boolean live : List.of(true,false)) {
            List<TranscriptCue> cues = new ArrayList<>();
            SpokenSentences stream = new SpokenSentences(cues,"vi",live,null);
            String raw = "tôi về rồi ngày mai chúng ta đi nhé ".repeat(12).trim();
            int time = 0;
            for (String token : raw.split(" ")) {
                stream.add(token,time,time+150);
                time += 200;
            }
            stream.finish();
            List<String> parts = new ArrayList<>();
            long last = 0;
            for (TranscriptCue cue : cues) {
                assertTrue(cue.startMs >= last && cue.endMs > cue.startMs);
                last = cue.endMs;
                parts.add(cue.sourceText);
            }
            assertEquals(raw,String.join(" ",parts));
        }
    }
}
