package com.aiplayer.android;

import java.util.regex.Pattern;

final class ChineseDialogueDetector {
    private static final Pattern QUESTION = Pattern.compile(
            "是不是|有没有|有沒有|能不能|要不要|想不想|会不会|會不會|为什么|為什麼|怎么|怎麼|哪里|哪裡|哪儿|哪兒"
            + "|什么|什麼|谁|誰|哪[个個]|多少|几[点點个個]|多[长長][时時][间間]|如何|难道|難道|真的假的|好不好|行不行|[对對]不[对對]");
    private static final Pattern INDIRECT = Pattern.compile(
            "不知道|不清楚|我知道|我想知道|告诉我|告訴我|他说|他說|我问|我問|无论|無論|不管|没什么|沒什麼|不知为什么");
    static final Pattern REPLY = Pattern.compile("是的|对啊|對啊|没错|沒錯|不对|不對|好吧|好的|好啊|有啊|知道了|当然|當然|等一下|没关系|沒關係|不知道");
    static final Pattern NEW_QUESTION = Pattern.compile("(?:你们?|你們|您|他|她)(?:要不要|想不想|是不是|能不能|会不会|會不會|有没有|有沒有)");
    static final Pattern NEXT = Pattern.compile("我想|我觉得|我覺得|你听我|你聽我|明天|我们|我們|现在|現在|这件事|這件事");

    static boolean question(String s) {
        if (s.endsWith("吗") || s.endsWith("嗎")) return true;
        return QUESTION.matcher(s).find() && !INDIRECT.matcher(s).find();
    }
}
