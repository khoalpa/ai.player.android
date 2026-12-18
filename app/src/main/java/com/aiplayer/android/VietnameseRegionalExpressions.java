package com.aiplayer.android;

import java.util.regex.Pattern;

final class VietnameseRegionalExpressions {
    static final Pattern NEGATIVE = Pattern.compile("không|hông|hổng|hem|khum|ko|khong");
    static final Pattern TAIL = Pattern.compile("nhé|nha|nghen|hen|nhỉ|ạ|hả|hử|chứ|à|ư|nè|ha|rứa|rồi|thôi|đấy|vậy");
    static final Pattern QUESTION = Pattern.compile("(?:^| )(?:chi|răng|răng rứa|ở mô|đi mô|chừng nào|sao dzậy)(?: |$)");
    private VietnameseRegionalExpressions() {}
}
