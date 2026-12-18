package com.aiplayer.android;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class VietnamesePunctuationRestorer {
    private static final Pattern LEAD = Pattern.compile("(?iu)^(trời đất ơi|trời ơi|nhân tiện|tuy nhiên|vâng|ừm|ừ|khoan đã|à mà|không(?= tôi )) ");
    private static final Pattern PAIR = Pattern.compile("(?iu)^(mặc dù|tuy|vì|bởi vì|nếu|dù|không phải|không những|không chỉ) (.+?) (nhưng|cho nên|nên|thì|mà còn|mà là|vẫn) (.+)$");
    private static final Pattern CHECK = Pattern.compile("(?iu) (đúng không|phải không|được không)$");
    private static final Pattern NAME = Pattern.compile("(?iu)\\b(?:hà nội|hồ chí minh|việt nam|đà nẵng|ai player|nguyễn văn an|trần thị mai)\\b");
    private static final Pattern STOP = Pattern.compile("[.!?,:;…][\"'”’)]*$");

    static String restore(String raw) {
        String text = VietnameseNormalizer.normalize(raw);
        if (text.isEmpty() || text.contains("://") || text.contains("@")) return text;
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher names = NAME.matcher(text);
        StringBuilder s = new StringBuilder();
        int from = 0;
        while (names.find()) {
            s.append(text,from,names.start());
            String name = names.group().toLowerCase(Locale.ROOT);
            int first = s.length();
            for (String part : name.split(" ")) {
                if (s.length() > first) s.append(' ');
                s.append(part.equals("ai") ? "AI" : Character.toUpperCase(part.charAt(0))+part.substring(1));
            }
            from = names.end();
        }
        text = s.append(text,from,text.length()).toString();
        text = Character.toUpperCase(text.charAt(0))+text.substring(1);
        text = LEAD.matcher(text).replaceFirst("$1, ");
        Matcher pair = PAIR.matcher(text);
        if (pair.matches() && !pair.group(2).endsWith(",")) text = pair.replaceFirst("$1 $2, $3 $4");
        if (STOP.matcher(text).find()) return text;
        if (VietnameseQuestionDetector.question(lower)) {
            if (!text.contains(",")) text = CHECK.matcher(text).replaceFirst(", $1");
            return text + "?";
        }
        if (lower.equals("trời ơi") || lower.equals("trời đất ơi") || lower.endsWith("tuyệt quá")) return text+"!";
        return text+".";
    }
}
