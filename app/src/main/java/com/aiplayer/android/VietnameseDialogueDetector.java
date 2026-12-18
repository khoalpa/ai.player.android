package com.aiplayer.android;

import java.util.regex.Pattern;

final class VietnameseDialogueDetector {
    static final Pattern REPLY = Pattern.compile("^(?:dạ|vâng|ừ|ừm|đúng rồi|đúng vậy|phải rồi|không phải|đâu có|thật à|thật sao|gì cơ|xin lỗi|cảm ơn|khoan đã|đợi một lát|chờ chút|tạm biệt|hẹn gặp lại|không tôi|chưa tôi)(?: |$)");
    static final Pattern NEW_TOPIC = Pattern.compile("^(?:hôm nay|ngày mai|sáng mai|chiều mai|tối nay|bây giờ|tuy nhiên|nhân tiện|à mà|hôm ni|bữa nay|bây giờ|vậy thì|tiếp theo)(?: |$)");
    static final Pattern NEW_SUBJECT = Pattern.compile("^(?:tôi|anh|chị|bạn|em|mình|chúng ta|chúng tôi|họ|cậu|tớ|con|cô ấy|anh ấy) (?:muốn|sẽ|đã|vừa|đang|có|không|cần|nên|phải|định|đi|nghĩ|biết|thấy|thích|là|vẫn|cũng|cảm thấy)(?: |$)");
    static final Pattern ASK = Pattern.compile("^(?:sao vậy|sao thế|mấy giờ|khi nào|chừng nào|bao giờ|tại sao|vì sao|răng rứa|ở mô|đi đâu|bạn có|anh có|chị có|em có)(?: |$)");
    static final Pattern SHORT = Pattern.compile("^(?:dạ|vâng|ừ|ừm|không|chưa|dạ có|dạ được|đúng rồi|dạ có anh|cảm ơn|được rồi|tạm biệt|xin chào|xin lỗi)$");
    private VietnameseDialogueDetector() {}
}
