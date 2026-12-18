package com.aiplayer.android;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;

final class VietnameseWordSegmenter {
    private static final class Node {
        Map<String,Node> children;
        boolean terminal;
        Node child(String word) { return children == null ? null : children.get(word); }
    }
    private static final Node ROOT = new Node();
    static final int COUNT = load();

    static void preload() { /* Class initialization builds the index once. */ }

    private static int insert(String phrase) {
        if (phrase.indexOf(' ') < 0) return 0;
        Node node = ROOT;
        for (String word : phrase.toLowerCase(Locale.ROOT).split(" ")) {
            if (node.children == null) node.children = new HashMap<>();
            node = node.children.computeIfAbsent(word, ignored -> new Node());
        }
        if (node.terminal) return 0;
        node.terminal = true;
        return 1;
    }

    private static BufferedReader reader(String path) throws IOException {
        InputStream input = VietnameseWordSegmenter.class.getResourceAsStream(path);
        if (input == null) throw new IOException(path);
        return new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
    }

    private static int load() {
        int count = 0;
        try (BufferedReader source = reader("/vi/Viet11K.txt")) {
            String line;
            while ((line = source.readLine()) != null) count += insert(line.trim());
        } catch (IOException ignored) { /* Supplementary phrases still work. */ }
        try (BufferedReader extra = reader("/vi_phrases.json")) {
            StringBuilder json = new StringBuilder();
            String line;
            while ((line = extra.readLine()) != null) json.append(line);
            JSONArray entries = new JSONArray(json.toString());
            for (int i = 0; i < entries.length(); i++) count += insert(entries.getString(i));
        } catch (IOException | org.json.JSONException ignored) { /* Keep the base dictionary. */ }
        return count;
    }

    // Select non-overlapping spans by coverage, preferring longer compounds on ties.
    static BitSet protectedCuts(List<VietnameseNormalizer.Token> tokens) {
        int n = tokens.size();
        int[] score = new int[n+1], next = new int[n];
        for (int i = n-1; i >= 0; i--) {
            score[i] = score[i+1];
            next[i] = i+1;
            Node node = ROOT;
            for (int j=i; j<n; j++) {
                if (j>i && tokens.get(j-1).punctuated) break;
                node = node.child(tokens.get(j).word);
                if (node == null) break;
                int value = score[j+1] + 10*(j-i+1) - 1;
                if (node.terminal && value >= score[i]) {
                    score[i] = value;
                    next[i] = j+1;
                }
            }
        }
        BitSet blocked = new BitSet();
        for (int i=0; i<n; i=next[i]) blocked.set(i,next[i]-1);
        return blocked;
    }
}
