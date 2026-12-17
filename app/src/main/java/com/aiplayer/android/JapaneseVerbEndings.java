package com.aiplayer.android;

import java.util.regex.Pattern;

final class JapaneseVerbEndings {
    // Longer forms precede their prefixes, particularly negatives and questions.
    private static final String QUESTIONS = "ませんでしたか|ませんか|でしょうか|でしたか|ましたか|ますか|ですか|ましょうか|なのか|ようか|だろうか|かな";
    private static final String POLITE = "ませんでした|ありません|ございます|ございました|ください|なさい|ましょう|でした|ました|ません|でしょう|です|ます";
    private static final String CASUAL = "かもしれない|なかった|ない|だろう|なのだ|んだ|だよ|だね|じゃん|ちゃった|てる|かも|すげえ|わかんない";
    static final Pattern ENDINGS = Pattern.compile("(?:" + QUESTIONS + "|" + POLITE + "|" + CASUAL
            + ")(?:よね|よ|ね|な(?!るほど)|ぞ|ぜ|わ)?");
    static final Pattern QUESTION = Pattern.compile("(?:" + QUESTIONS + ")$");
    static final Pattern FORMAL = Pattern.compile("(?:" + POLITE + ")(?:よね|よ|ね)?$");
    static final Pattern FINISHED = Pattern.compile("(?:" + POLITE + "|" + CASUAL + ")(?:よね|よ|ね|な|ぞ|ぜ|わ)?$");

    private JapaneseVerbEndings() {}
}
