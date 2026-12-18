package com.aiplayer.android;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class VietnamesePhraseProtector {
    private static final Pattern TITLE = Pattern.compile("(?iu)(?:gs|pgs|ts|ths|bs|ks|ls|tp|q|p|th|pgs\\.ts|[a-zđ])\\.");
    private static final Pattern ENTITY = Pattern.compile(
            "(?:\\p{Lu}[\\p{Ll}\\p{M}]+\\h+){1,3}\\p{Lu}[\\p{Ll}\\p{M}]+"
            + "|(?iu:\\b(?:nguyễn|trần|phạm|lê|vũ|phùng|đỗ|hoàng|bùi)\\h+(?:thị|văn|minh|ngọc|quang|đức|thu|thanh)\\h+[\\p{L}\\p{M}]+"
            + "|(?:\\+84|0)\\d{2,3}(?:\\h+\\d{3}){2}|\\d{1,2}[:h]\\d{2}|\\d{1,2}/\\d{1,2}/\\d{4}"
            + "|(?:\\d[\\d.,]*|(?:một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười|mươi|lăm|trăm|nghìn|ngàn|triệu|tỷ)(?:\\h+(?:một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười|mươi|lăm|trăm|nghìn|ngàn|triệu|tỷ)){0,10})"
            + "\\h*(?:(?:triệu|nghìn|tỷ)\\h+đồng|đồng|phần\\h+trăm|giờ(?:\\h+(?:\\d+|ba\\h+mươi)\\h+phút)?|vnd|vnđ|usd|km/h|kg|%))");
    private final BitSet blocked = new BitSet();

    VietnamesePhraseProtector(String text, SlangNormalizer slang) {
        Matcher m = ENTITY.matcher(text);
        while (m.find()) blocked.set(m.start()+1,m.end());
        if (slang != null) slang.protectForms(text,blocked);
    }

    boolean blocked(int cut,String token) {
        return blocked.get(cut) || token.endsWith(".") && TITLE.matcher(token).matches();
    }
}
