package com.aiplayer.android;

import java.util.regex.Pattern;

final class KoreanVerbEndings {
    static final Pattern END = Pattern.compile(
            "[가-힣]니[다까]|[가-힣]시다|십시오|주세요|세요|인가요|나요|까요"
            + "|(?:했|않았|않겠|겠|었|았|됐)어요|맞아요|그래요|갈래요|바빠요|워요|봐요|어요|아요|해요"
            + "|실래요|할래요|진짜요|잠깐만요|거든요|군요|잖아요|죠|와요|돼요|줘요"
            + "|는데요|은데요|네요|지요|거예요|할게요|게요|이에요|아니에요|예요|가요"
            + "|왜요|아니요|맞아|그래|구나|했다|한다|였다|이다|할게|됐어|했어|었어|았어|갈래|거야|뭐야|겠어");
    static final Pattern QUESTION = Pattern.compile("(?:인가요|나요|까요|왜요|뭐야|할래요?|갈래요?|실래요|니까)$");
    static final Pattern POLITE = Pattern.compile("(?:[가-힣]니다|십시오|세요|요|죠|시다)$");

    static int strength(String ending) {
        if (ending.endsWith("니다") || ending.endsWith("니까") || ending.endsWith("시다")) {
            if (!KoreanHangul.formalStem(ending.charAt(0))) return 0;
            return ending.endsWith("니까") ? 100 : 80;
        }
        if (QUESTION.matcher(ending).find()) return 100;
        return POLITE.matcher(ending).find() ? 65 : 45;
    }

    private KoreanVerbEndings() {}
}
