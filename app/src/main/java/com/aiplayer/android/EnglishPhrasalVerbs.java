package com.aiplayer.android;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;

final class EnglishPhrasalVerbs {
    private static final class Node {
        final Map<String, Node> next = new HashMap<>();
        boolean terminal;
    }
    private static final Node ROOT = new Node();
    private static final Map<String, Node> FORMS = new HashMap<>();
    static final int COUNT = load();

    private static int load() {
        try (InputStream stream = EnglishPhrasalVerbs.class.getResourceAsStream("/en_phrases.json")) {
            if (stream == null) return 0;
            BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            StringBuilder json = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) json.append(line);
            JSONArray phrases = new JSONArray(json.toString());
            for (int i = 0; i < phrases.length(); i++) {
                Node node = ROOT;
                for (String word : phrases.getString(i).split(" ")) {
                    node = node.next.computeIfAbsent(word, k -> new Node());
                }
                node.terminal = true;
            }
            for (String group : ("get got gotten getting;go went gone going;take took taken taking;give gave given giving;"
                    + "make made making;find found;run ran running;put putting;bring brought;come came coming;break broke broken breaking;"
                    + "keep kept;turn turned turning;do did done doing does;hold held;catch caught;fall fell fallen;set setting;"
                    + "cut cutting;think thought;write wrote written writing;grow grew grown;stand stood;leave left leaving;"
                    + "pay paid;feel felt;wake woke woken waking;throw threw thrown;come comes;try tried tries;lie lay lain lying").split(";")) {
                String[] words = group.split(" ");
                for (int i = 1; i < words.length; i++) FORMS.put(words[i], ROOT.next.get(words[0]));
            }
            return phrases.length();
        } catch (Exception unavailable) {
            return 0; // Keep basic segmentation available if a package omits Java resources.
        }
    }

    private static Node base(String word) {
        Node node = ROOT.next.get(word);
        if (node == null) node = FORMS.get(word);
        if (node != null) return node;
        int suffix = word.endsWith("ing") ? 3 : word.endsWith("ed") ? 2 : word.endsWith("s") ? 1 : 0;
        if (suffix == 0 || word.length() <= suffix + 1) return null;
        String stem = word.substring(0, word.length() - suffix);
        node = ROOT.next.get(stem);
        if (node == null) node = ROOT.next.get(stem + "e");
        if (node == null && stem.endsWith("e")) node = ROOT.next.get(stem.substring(0, stem.length() - 1));
        if (node == null && stem.charAt(stem.length()-1) == stem.charAt(stem.length()-2))
            node = ROOT.next.get(stem.substring(0, stem.length()-1));
        return node;
    }

    static int last(String[] words, int i) {
        Node root = base(words[i]);
        if (root == null) return i;
        Node node = root;
        int best = i;
        for (int j = i + 1; j < words.length; j++) {
            node = node.next.get(words[j]);
            if (node == null) break;
            if (node.terminal) best = j;
        }
        if (best == i && EnglishGrammarRules.SEPARABLE.matcher(words[i]).matches()) {
            for (int j = i + 2; j < Math.min(words.length, i + 6); j++) {
                if (!words[j - 1].equals("it") && EnglishGrammarRules.SUBJECT.matcher(words[j - 1]).matches()) break;
                if (j > i + 2 && !words[i+1].matches("the|an?|my|your|our|his|her|their|this|that")) break;
                Node particle = root.next.get(words[j]);
                if (particle != null && particle.terminal && EnglishGrammarRules.PARTICLE.matcher(words[j]).matches()) return j;
            }
        }
        return best;
    }
}
