package com.aiplayer.android;

import java.util.regex.Pattern;

final class JapaneseDialogueDetector {
    static final Pattern START = Pattern.compile(
            "はい|うん|そうです|もちろん|いいえ|いや|違います|違う|そうですね|なるほど|本当ですか"
            + "|えっ|ええ|まさか|本当に|ごめん|すみません|申し訳ありません|ありがとう|ところで|さて"
            + "|それでは|じゃあ|ちょっと待って|待ってください|いいですね|一緒に|何時|明日は|私[はも]|次に|しかし");
    static final Pattern LEAD = Pattern.compile("^(はい(?!り|る|っ)|いいえ|じゃあ|ところで|それでは|うん|なるほど)(?=[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}])");
    static final Pattern FOLLOW_UP = Pattern.compile("^(?:とても|すごく|少し|その後|それから|まだ|もう|本当に).+");
    static final Pattern EXCLAMATION = Pattern.compile("(?:すげえ|やった|まさか|えっ|すごい|やめろ|しろ)$");

    private JapaneseDialogueDetector() {}
}
