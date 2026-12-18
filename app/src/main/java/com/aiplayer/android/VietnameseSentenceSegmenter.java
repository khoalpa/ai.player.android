package com.aiplayer.android;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntToLongFunction;
import java.util.regex.Pattern;

final class VietnameseSentenceSegmenter {
    private static final Pattern END = Pattern.compile("[.!?…]+[\"'”’)]*$");
    private static final Pattern INTRO = Pattern.compile("tại sao|vì sao|khi nào|bao giờ|sao|chừng nào|làm sao|có phải");
    private static final Pattern LEAD = Pattern.compile("^(?:tôi|anh|chị|em|bạn|chúng ta|mình) (?:đã|sẽ|đang|muốn|có|đi|phải|vừa|thích|thấy|định|cần)\\b");
    private static final Pattern REPORTED = Pattern.compile("(?:^| )(?:rằng|biết|nghĩ|nói|hỏi|mong|muốn|thấy|tưởng|hy vọng|cho rằng|tự hỏi|không hiểu|chắc|nếu|vì|khi|để)$");

    static List<Integer> text(String text,int width,IntToLongFunction clock,boolean pages,SlangNormalizer slang) {
        return plan(text,width,null,null,false,pages,slang,clock);
    }

    static List<Integer> plan(String raw,int width,long[] times,int[] gaps,boolean live,
                              boolean pages,SlangNormalizer slang,IntToLongFunction clock) {
        List<VietnameseNormalizer.Token> tokens = VietnameseNormalizer.tokens(raw);
        int n = tokens.size(), length = raw.length();
        if (n == 0) return length == 0 ? List.of() : List.of(length);
        BitSet compounds = VietnameseWordSegmenter.protectedCuts(tokens);
        VietnamesePhraseProtector entities = new VietnamesePhraseProtector(raw,slang);
        StringBuilder analysis = new StringBuilder();
        int[] offsets = new int[n+1];
        for (int i=0;i<n;i++) {
            offsets[i] = analysis.length();
            VietnameseNormalizer.Token token = tokens.get(i);
            analysis.append(token.word);
            if (END.matcher(raw.substring(token.start,token.end)).find()) analysis.append('.');
            analysis.append(' ');
        }
        offsets[n] = analysis.length();
        String normalized = analysis.toString();
        BitSet paired = VietnameseGrammarRules.paired(normalized);
        int[] scores = new int[length+1], counts = new int[length+1];
        Arrays.fill(scores,Integer.MIN_VALUE);
        scores[0] = scores[length] = 0;
        counts[length] = n;
        if (clock != null) {
            times = new long[length+1];
            times[0] = clock.applyAsLong(tokens.get(0).start);
            times[length] = clock.applyAsLong(length-1);
        }
        int section = 0;
        for (int i=0;i<n-1;i++) {
            VietnameseNormalizer.Token token = tokens.get(i);
            int cut = token.end, next = tokens.get(i+1).start;
            if (gaps != null && gaps[cut] < 0) continue;
            counts[cut] = i+1;
            if (clock != null) times[cut] = clock.applyAsLong(next);
            String surface = raw.substring(token.start,cut);
            boolean paragraph = raw.substring(cut,next).contains("\n");
            if (!paragraph && entities.blocked(cut,surface)) continue;
            if (paragraph || END.matcher(surface).find()) {
                scores[cut] = 150;
                section = i+1;
                continue;
            }
            boolean compound = compounds.get(i);
            if (compound && !token.word.equals("không")) continue;
            int gap = gaps == null ? 0 : gaps[cut];
            String left = normalized.substring(offsets[Math.max(section,i-29)],offsets[i+1]-1);
            String right = normalized.substring(offsets[i+1],offsets[Math.min(n,i+9)]-1);
            String word = token.word;
            boolean pair = paired.get(offsets[i+1]-1);
            boolean tail = VietnameseRegionalExpressions.TAIL.matcher(word).matches();
            boolean negative = VietnameseGrammarRules.NEGATION.matcher(left).find();
            boolean reply = VietnameseDialogueDetector.REPLY.matcher(right).find();
            boolean ask = VietnameseDialogueDetector.ASK.matcher(right).find();
            boolean topic = VietnameseDialogueDetector.NEW_TOPIC.matcher(right).find();
            boolean subject = VietnameseDialogueDetector.NEW_SUBJECT.matcher(right).find();
            boolean shortReply = VietnameseDialogueDetector.SHORT.matcher(left).matches();
            boolean question = (negative || reply || subject || ask || gap > 0)
                    && VietnameseQuestionDetector.question(left);
            if (compound && !(question && reply)) continue;
            if (negative && !question && !shortReply) continue;
            boolean linked = VietnameseGrammarRules.CONTINUE.matcher(right).find()
                    || REPORTED.matcher(left).find()
                    || INTRO.matcher(left).matches();
            int value = gap >= 750 ? 85 : gap >= 500 ? 50 : gap >= 300 ? 25 : 0;
            if (gap >= 550) value += 50;
            if (surface.endsWith(",") || surface.endsWith(";") || surface.endsWith(":")) value += pages ? 90 : 25;
            if (tail) value += 45;
            if (topic) value += 35;
            if (reply) value += 70;
            if (subject) value += 40;
            if (ask) value += 40;
            if (question && (right.equals("không") || right.equals("chưa") || right.equals("có"))) value += 150;
            if (question && (reply || subject || ask || gap >= 300)) value += 90;
            if ((topic || subject || ask || reply) && (shortReply || tail || i-section >= 3
                    && LEAD.matcher(left).find())) value += 65;
            if (shortReply && (ask || subject || topic)) value += 40;
            if (topic && i-section >= 4) value += 65;
            if (i-section < 2 && !shortReply && !question && !tail) value -= 35;
            if (VietnameseGrammarRules.INCOMPLETE.matcher(word).matches() && !shortReply) value -= 70;
            if (pair || linked) value = pages ? (linked ? 85 : value-40) : Math.min(50,value-80);
            if (gap >= 1200 && !pair && !linked) value = Math.max(150,value);
            scores[cut] = pages ? Math.min(95,value) : value;
            if (value >= 100 && !pages) section = i+1;
        }
        return SentenceBoundaryOptimizer.solve(scores,width,times,live ? 8000 : 15000,pages,counts,
                pages ? 20 : live ? 32 : 45);
    }
}
