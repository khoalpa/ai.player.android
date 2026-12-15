package com.aiplayer.android;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class TelegramReadingHistory {
    static final class Position {
        final String channel;
        final String post;
        final int offset;
        final boolean expanded;
        final boolean translated;
        final String speechKey;
        final int sentence;
        private long savedAt = System.currentTimeMillis();

        Position(String channel, String post, int offset, boolean expanded, boolean translated,
                 String speechKey, int sentence) {
            this.channel = channel;
            this.post = post;
            this.offset = offset;
            this.expanded = expanded;
            this.translated = translated;
            this.speechKey = speechKey;
            this.sentence = sentence;
        }

        static Position read(JSONObject item) throws JSONException {
            Position result = new Position(item.getString("channel"), item.getString("post"),
                    item.optInt("offset"), item.optBoolean("expanded"), item.optBoolean("translated"),
                    item.optString("speechKey"), item.optInt("sentence"));
            result.savedAt = item.optLong("savedAt");
            return result;
        }

        JSONObject json() throws JSONException {
            return new JSONObject().put("channel", channel).put("post", post).put("offset", offset)
                    .put("expanded", expanded).put("translated", translated)
                    .put("speechKey", speechKey).put("sentence", sentence).put("savedAt", savedAt);
        }
    }

    private final SharedPreferences preferences;
    private final int limit;

    TelegramReadingHistory(SharedPreferences preferences, int limit) {
        this.preferences = preferences;
        this.limit = limit;
    }

    static String channel(TelegramLink post) {
        if (post.isComment() || (!post.isPublicPost() && !post.isPrivatePost())) return null;
        if (post.isPublicPost()) return "https://t.me/" + post.source.channel.toLowerCase(Locale.ROOT);
        String[] path = post.url.getPath().split("/");
        return "https://t.me/c/" + path[2];
    }

    List<Position> list(String account) {
        List<Position> positions = new ArrayList<>();
        if (account == null) return positions;
        try {
            JSONArray entries = new JSONArray(preferences.getString("reading:" + account, "[]"));
            for (int i = 0; i < entries.length(); i++) positions.add(Position.read(entries.getJSONObject(i)));
        } catch (JSONException invalid) {
            // Keep any valid entries read before malformed data.
        }
        return positions;
    }

    void save(String account, Position position) {
        if (account == null) return;
        List<Position> positions = list(account);
        positions.removeIf(entry -> entry.channel.equals(position.channel));
        positions.add(0, position);
        write(account, positions);
    }

    void remove(String account, String channel) {
        List<Position> positions = list(account);
        if (positions.removeIf(entry -> entry.channel.equals(channel))) write(account, positions);
    }

    private void write(String account, List<Position> positions) {
        try {
            JSONArray entries = new JSONArray();
            for (int i = 0; i < Math.min(limit, positions.size()); i++) entries.put(positions.get(i).json());
            preferences.edit().putString("reading:" + account, entries.toString()).apply();
        } catch (JSONException invalid) {
            // Keep the previously saved history.
        }
    }
}
