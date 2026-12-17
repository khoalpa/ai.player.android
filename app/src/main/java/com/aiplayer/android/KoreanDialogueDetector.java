package com.aiplayer.android;

import java.util.regex.Pattern;

final class KoreanDialogueDetector {
    static final Pattern START = Pattern.compile("네|예|응|그래|맞아|아니|그렇죠|알겠|정말|진짜|설마|대박|미안|죄송|고마워|감사"
            + "|잠깐|잠시|그런데|근데|그리고|그러면|글쎄|안녕|왜요|같이|좋아요|몇시|저는|나는|우리|내일|오늘|어디|언제|어떻게|뭐|무슨|누구|지금");
    static final Pattern SHORT = Pattern.compile("^(?:네|예|응|아니요|그래|맞아요|좋아요|고마워|미안해|감사합니다|안녕하세요|잠시만요)$");
    static final Pattern INTERROGATIVE = Pattern.compile("누구|무엇|뭐|어디|언제|왜|어떻게|얼마|몇|무슨|어느|어떤");
    static final Pattern FOLLOW = Pattern.compile("^(?:정말|아주|너무|무척|또|특히|그래서).+");
    private static final Pattern ANSWER = Pattern.compile("[ \\t]*(?:네|예|응|아니요)(?:[ ,.!]|$)");

    static boolean answerAt(String text, int offset) {
        return ANSWER.matcher(text).region(offset, text.length()).lookingAt();
    }

    static boolean question(String s, boolean answerFollows) {
        if (KoreanGrammarRules.INDIRECT.matcher(s).find() && !s.endsWith("까요") && !s.endsWith("나요")) return false;
        if (s.endsWith("니까")) return s.length() > 2 && KoreanHangul.formalStem(s.charAt(s.length() - 3));
        return KoreanVerbEndings.QUESTION.matcher(s).find()
                || INTERROGATIVE.matcher(s).find() && (s.endsWith("요") || s.endsWith("죠"))
                || answerFollows && (s.endsWith("있어요") || s.endsWith("돼요") || s.endsWith("세요"));
    }

    private KoreanDialogueDetector() {}
}
