package com.aiplayer.android;

import java.util.regex.Pattern;

final class VietnameseQuestionDetector {
    private static final Pattern INDIRECT = Pattern.compile(
            "(?:^| )(?:không biết|chưa biết|muốn biết|tự hỏi|không hiểu|không rõ|hỏi tôi|hỏi em|đang nghĩ xem|suy nghĩ xem|khong biet)(?: |$)");
    private static final Pattern WH = Pattern.compile(
            "(?:^| )(?:tại sao|vì sao|sao lại|khi nào|bao giờ|bao nhiêu|bao lâu|mấy giờ|lúc nào|ở đâu|đi đâu|làm sao|thế nào|cái nào|cái gì|chuyện gì|làm gì|hay là|mấy tuổi|vì sao|người nào|của ai)(?: |$)");
    private static final Pattern END = Pattern.compile(
            "(?:^| )(?:hả|à|ư|nhỉ|chứ|phải không|đúng không|được không|hay không|chưa|sao vậy|thật sao|gì cơ|vậy sao|sao thế|là ai|đâu|gì)(?: (?:anh|chị|em|ạ|vậy|nhỉ))?$");
    private static final Pattern PLAIN = Pattern.compile(
            "^(?:tai sao|khi nao|bao gio|may gio|vi sao|o dau|lam sao|ai) | (?:khong|chua|phai khong|duoc khong|o dau|may gio|the nao)$");
    private static final Pattern SUBJECT = Pattern.compile("(?:^| )(?:bạn|anh|chị|em|cậu|mày|cháu|con|cô|chú|ban|anh ấy|mọi người)(?: |$)");

    static boolean question(String s) {
        if (s.isEmpty() || s.equals("không") || s.equals("chưa") || s.equals("khong")
                || s.startsWith("làm gì có ") || s.startsWith("đâu có ") || s.endsWith("đâu mà")) return false;
        if (s.endsWith(" đúng không") || s.endsWith(" phải không")) return true;
        if (INDIRECT.matcher(s).find()) return false;
        int pos = s.lastIndexOf(' ');
        if (pos > 0 && VietnameseRegionalExpressions.NEGATIVE.matcher(s.substring(pos+1)).matches()) {
            return SUBJECT.matcher(s).find() || s.contains(" có ") || s.startsWith("có ")
                    || s.endsWith(" được không") || s.endsWith(" hay không") || s.startsWith("co ");
        }
        if (s.contains("không ") && (s.endsWith(" đâu") || s.endsWith(" gì"))) return false;
        if (s.startsWith("không phải ") || s.startsWith("chẳng có ") || s.endsWith(" gì cả")) return false;
        return END.matcher(s).find() || WH.matcher(s).find() || VietnameseRegionalExpressions.QUESTION.matcher(s).find()
                || s.startsWith("ai ") || s.startsWith("sao ") || s.startsWith("chẳng lẽ ")
                || s.startsWith("lẽ nào ") || s.startsWith("có phải ")
                || s.equals(VietnameseNormalizer.fold(s)) && PLAIN.matcher(s).find();
    }

    private VietnameseQuestionDetector() {}
}
