package com.aiplayer.android;

import java.util.regex.Pattern;

final class KoreanGrammarRules {
    static final Pattern FIXED = Pattern.compile(
            "[가-힣]?지않는게아니(?:에요|다|었습니다)|[가-힣]?지(?:않|못|말|마세요)(?:았|했|는|아|해|을)?(?:습니다|어요|요|다)?"
            + "|[가-힣]수(?:없|있)(?:었)?(?:습니다|어요|다|는)?|필요없|적이없|리가없|게아니|고싶|고있|야하|것같|적이있"
            + "|게되|기로하|려고하|도되|뿐만아니라|는중|기때문에|기위해서|자마자|더라도|으면서"
            + "|(?:는지|인지)(?:모르|알|몰라)|냐고물어|라고하|다고생각|[가-힣]지마");
    static final Pattern CLAUSE = Pattern.compile("지만|기때문에|기위해서|자마자|더라도|으면서|면서|하려고|해서|아서|어서|으면|는데(?!요)|은데(?!요)");
    static final Pattern CONTINUES = Pattern.compile("라고|다고|냐고|라는|면서|지만|는데|거나|기때문|고싶|고있|지않|지못|지마|고말|고생각|고물|고했");
    static final Pattern INDIRECT = Pattern.compile("는지|인지|냐고|라고하|다고생각|지모르|지몰라|지알");
    static final String PARTICLES = "은는이가을를에의와과도만고로";
    private KoreanGrammarRules() {}
}
