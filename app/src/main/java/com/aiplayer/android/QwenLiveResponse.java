package com.aiplayer.android;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.List;

final class QwenLiveResponse {
    private QwenLiveResponse() {}

    static String completeItems(byte[] bytes, boolean analysis, List<Integer> fragmentRows) {
        String json = new String(bytes, StandardCharsets.UTF_8);
        StringBuilder preview = new StringBuilder();
        int array = json.indexOf('[');
        if (array < 0) return "";
        boolean quoted = false;
        boolean escaped = false;
        int depth = 0;
        int start = -1;
        for (int i = array + 1; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (quoted) {
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') quoted = false;
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == '{') {
                if (depth++ == 0) start = i;
            } else if (ch == '}' && depth > 0 && --depth == 0) {
                appendItem(preview, json.substring(start, i + 1), analysis, fragmentRows);
            } else if (ch == ']' && depth == 0) {
                break;
            }
        }
        return preview.toString();
    }

    private static void appendItem(StringBuilder preview, String json, boolean analysis,
                                   List<Integer> fragmentRows) {
        try {
            JSONObject item = new JSONObject(json);
            int id = item.optInt("id", -1);
            String text = item.optString(analysis ? "fact" : "text").trim();
            if (id < 0 || id >= fragmentRows.size() || text.isEmpty()) return;
            if (preview.length() > 0) preview.append('\n');
            preview.append("Câu ").append(fragmentRows.get(id) + 1).append(" · ").append(text);
        } catch (JSONException ignored) {
            // The final response is validated independently of this preview.
        }
    }
}
