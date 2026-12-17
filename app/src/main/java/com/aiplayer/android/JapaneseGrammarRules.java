package com.aiplayer.android;

import java.util.regex.Pattern;

final class JapaneseGrammarRules {
    static final Pattern FIXED = Pattern.compile(
            "わけでは(?:ありませんでした|ありません|なかった|ない)|なければ(?:ならなかった|なりません|ならない)"
            + "|なくてはいけない|てはいけない|て(?:もいい|しまった|くれてありがとう)|ことが(?:できる|できます|ある|あります)"
            + "|ようになる|つもりです|かもしれ(?:ません|ない)|に違いない|ほうがいい|しなきゃ|なくちゃ|なきゃ"
            + "|か(?:どうか|分かりません|分からない|わからない|知っている|と思った)|のか教えてください"
            + "|(?:です|ます|でした|ました|ません)(?:けれども|けど|ので|から|が|のに)|という|と思って|ながら|たり");
    static final Pattern CONTINUATION = Pattern.compile(
            "けれども|けど|から|ので|のに|なら|れば|たら|ながら|たり|という|と思|って|とか|かどうか|かもしれ|わけ|こと|ように|が|し、|のです|んです|と[言聞答]|か[分知]|かわか");
    static final Pattern CLAUSE = Pattern.compile("ですが|ますが|けれども|けど|ので(?!す|し)|のに|なければならないので|ながら|たら|ならば");
    static final String PARTICLES = "はがをにへでのともて";
    static final String PUNCTUATION = "。！？!?、，,；：…」』”";
    static final Pattern TERMINAL = Pattern.compile("[。！？!?]+[」』”’）]*|\\.(?=\\s)|\\R+");
    private JapaneseGrammarRules() {}
}
