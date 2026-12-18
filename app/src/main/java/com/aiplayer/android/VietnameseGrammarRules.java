package com.aiplayer.android;

import java.util.BitSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class VietnameseGrammarRules {
    static final Pattern INCOMPLETE = Pattern.compile("đã|đang|sẽ|vừa|mới|định|sắp|muốn|nên|cần|phải|là|của|và|hay|hoặc|rằng|vì|nếu|với|trong|những|các|cho|để|nhưng|rất|vẫn|mà|thì|đến|từ|tại|bằng");
    static final Pattern CONTINUE = Pattern.compile("^(?:và|nhưng|vì|bởi vì|cho nên|nên|thì|mà|rằng|khi|hay là|hay không|hoặc|còn hơn|vẫn|được không)(?: |$)");
    static final Pattern NEGATION = Pattern.compile("(?:^| )(?:không thể|không cần|không nên|không phải|không có|không còn|không bao giờ|chưa từng|chưa chắc|không hẳn|đâu có|làm gì có|chẳng|chưa|không|hổng|hông|ko|khum)$");
    private static final Pattern PAIRS = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{M}])(?:bởi vì|vì|do|mặc dù|tuy|nếu|hễ|chỉ cần|không những|không chỉ|không phải|càng|vừa|hoặc|thà|dù|nhờ|để|khi)(?![\\p{L}\\p{M}])");

    static BitSet paired(String text) {
        BitSet result = new BitSet();
        Matcher m = PAIRS.matcher(text);
        while (m.find()) {
            String open = m.group();
            String close;
            switch (open) {
                case "bởi vì": case "vì": case "do": close = "nên"; break;
                case "mặc dù": case "tuy": close = "nhưng"; break;
                case "không những": case "không chỉ": close = "mà còn"; break;
                case "không phải": close = "mà"; break;
                case "chỉ cần": close = "là"; break;
                case "dù": close = "vẫn"; break;
                case "thà": close = "còn hơn"; break;
                case "nhờ": close = "mà"; break;
                case "càng": case "vừa": case "hoặc": close = open; break;
                default: close = "thì";
            }
            int limit = Math.min(text.length(),m.end()+160);
            for (int i=m.end(); i<limit; i++) {
                if (".?!\n".indexOf(text.charAt(i)) >= 0) break;
                if (text.startsWith(" "+close+" ",i)) {
                    result.set(m.start()+1,i+close.length()+2);
                    break;
                }
            }
        }
        return result;
    }

    private VietnameseGrammarRules() {}
}
