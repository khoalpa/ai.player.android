package com.aiplayer.android;

import java.util.regex.Pattern;

final class EnglishGrammarRules {
    static final Pattern SEPARABLE = Pattern.compile("turn(?:s|ed|ing)?|pick(?:s|ed|ing)?|put|putting|give|gave|given|take|took|taken|bring|brought|throw|threw|call|switch|look|write|wrote|hand|set|cut|figure");
    static final Pattern PARTICLE = Pattern.compile("on|off|up|down|out|in|back|over|away");
    static final Pattern SUBJECT = Pattern.compile("i|we|you|he|she|it|they|there|this|that|these|those");
    static final Pattern AUX = Pattern.compile("am|is|are|was|were|do|does|did|have|has|had|can|could|may|might|must|will|would|shall|should|cannot|[a-z]+n't");
    static final Pattern INCOMPLETE = Pattern.compile("a|an|the|my|our|her|their|his|your|its|to|from|of|at|by|in|with|for|on|and|but|or|very|really|quite|extremely|if|unless|because|although|while|which|whose|either|neither|whether|than|that|who|when|as|without");
    static final Pattern VERB = Pattern.compile("want|think|know|believe|need|feel|see|saw|went|go|bought|got|like|love|hate|say|said|came|come|made|make|work|live|look|sound|mean|understand|[a-z]+(?:ed|ing|s)");
    static final Pattern LINK = Pattern.compile("and|or|but|nor|so|then|how|what|if|unless|because|although|while|since|that|when|where|which|who|whom|whose|why|whether|until|before|after|though");
    static final Pattern NEGATIVE = Pattern.compile("not|never|cannot|[a-z]+n't");
    static final Pattern FIXED = Pattern.compile(
            "(?i)\\b(?:(?:do|does|did|can|could|will|would|should|must|have|had|has|is|are|was|were)\\s+not"
            + "|not\\s+(?:necessarily|at\\s+all|only)|no\\s+longer|nothing\\s+but|hardly\\s+ever"
            + "|even\\s+though|but\\s+also|as\\s+soon\\s+as|as\\s+long\\s+as|(?:want|need|have|going|used)\\s+to"
            + "|i\\s+(?:mean|think|believe|wonder)|you\\s+know|(?:do|does|did|is|are|have|can|could|would|will|should|must|might|may)\\s+(?:you|we|they|he|she|it))\\b");

    static boolean predicate(String word) {
        return AUX.matcher(word).matches() || VERB.matcher(word).matches();
    }
}
