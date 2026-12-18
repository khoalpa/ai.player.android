package com.aiplayer.android;

import java.util.Locale;
import java.util.regex.Pattern;

final class LanguageSegmentationProfile {
    final Locale locale;
    final int pauseMs, durationMs, chars;
    final Pattern ending, starter, incomplete;

    static LanguageSegmentationProfile of(String tag) {
        Locale locale = Locale.forLanguageTag(tag == null ? "" : tag.replace('_', '-'));
        switch (locale.getLanguage()) {
            case "zh": return new LanguageSegmentationProfile(locale, 500, 6000, 32,
                    "吗|呢|吧|啊|了|嗎", "你要不要|我觉得|但是|然后|我们|明天|你是", "因为|如果|但是|和|的");
            case "ja": return new LanguageSegmentationProfile(locale, 550, 12000, 60,
                    "ですか|ですね|ますか|でした|ません|です|ます|ました", "一緒に|それでは|しかし|次に|私", "から|ですが|けど|ので");
            case "ko": return new LanguageSegmentationProfile(locale, 550, 12000, 75,
                    "습니다|니다|어요|아요|까요|세요", "그런데|저는|우리|다음", "그리고|하지만");
            case "th": return new LanguageSegmentationProfile(locale, 550, 7000, 70,
                    "ครับ|ค่ะ|คะ", "แล้ว|คุณ|ผม|ฉัน", "และ|แต่");
            case "vi": return new LanguageSegmentationProfile(locale, 550, 15000, 220,
                    "\\b(?:rồi|nhé|không|ạ)", "(?:ngày mai|tuy nhiên|bây giờ|chúng ta|vậy thì)\\b", "\\b(?:và|vì|nhưng|nếu|của|để)");
            case "en": return western(locale, "however|then|meanwhile|welcome back", "and|but|because|if|the|of|to");
            case "fr": return western(locale, "cependant|ensuite|pourtant", "et|mais|parce que|de");
            case "de": return western(locale, "dann|allerdings|danach", "und|aber|weil|dass|wenn");
            case "ru": return western(locale, "однако|затем|теперь", "и|но|если|что");
            case "ar": return western(locale, "ثم|لكن|الآن", "و|لأن|إذا");
            default: return new LanguageSegmentationProfile(locale, 700, 8000, 120, "(?!)", "(?!)", "(?!)");
        }
    }

    private static LanguageSegmentationProfile western(Locale locale, String next, String join) {
        boolean en = "en".equals(locale.getLanguage());
        return new LanguageSegmentationProfile(locale, en ? 550 : 700, en ? 15000 : 8000,
                en ? 220 : 120, "(?!)", "(?:" + next + ")\\b", "\\b(?:" + join + ")");
    }

    private LanguageSegmentationProfile(Locale locale, int pause, int duration, int chars,
                                        String ends, String starts, String joins) {
        this.locale = locale;
        pauseMs = pause;
        durationMs = duration;
        this.chars = chars;
        ending = Pattern.compile("(?iu)(?:" + ends + ")$");
        starter = Pattern.compile("(?iu)^(?:" + starts + ")");
        incomplete = Pattern.compile("(?iu)(?:" + joins + ")$");
    }
}
