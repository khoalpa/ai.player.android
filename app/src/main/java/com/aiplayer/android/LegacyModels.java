package com.aiplayer.android;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

final class LegacyModels {
    private LegacyModels() {}

    static void migrate(Activity activity) {
        SharedPreferences prefs = activity.getPreferences(Context.MODE_PRIVATE);
        if (prefs.getBoolean("removed_improvement_v24", false)) return;
        activity.getSharedPreferences("task_models", Context.MODE_PRIVATE).edit()
                .remove("ORIGINAL").remove("TRANSLATED").apply();
        activity.getSharedPreferences(AppSettings.PREFS, Context.MODE_PRIVATE).edit()
                .remove("qwenProcessor").apply();
        activity.deleteSharedPreferences("improvement_reviews");
        activity.deleteSharedPreferences("context_translation_models");
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith("source_corrections_") || key.startsWith("translation_corrections_"))
                editor.remove(key);
        }
        editor.putBoolean("removed_improvement_v24", true).apply();
    }

    private static final String GEMMA = "translategemma-4b", HY = "hy-mt1.5-1.8b";

    static boolean retiredTranslation(String id) {
        return GEMMA.equals(id) || HY.equals(id);
    }

    private static void addPack(List<File> files, File root, String id, String filename) {
        for (String suffix : List.of("", ".backup", ".import")) {
            File directory = new File(root, id + suffix);
            for (String extension : List.of("", ".part")) {
                File file = new File(directory, filename + extension);
                if (file.isFile()) files.add(file);
            }
        }
    }

    static String names(File root) {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (File file : files(root)) {
            String name = file.getName();
            names.add(name.startsWith("HY-") ? "HY-MT" : name.startsWith("translate") ? "TranslateGemma"
                    : name.startsWith("Qwen") ? "Qwen3" : "Gemma 3 IT");
        }
        return String.join(" / ", names);
    }

    private static List<File> files(File root) {
        File directory = new File(root, "context-model");
        List<File> files = new ArrayList<>();
        for (String name : List.of("Qwen3-4B-Q4_K_M.gguf", "Qwen3-1.7B-Q4_K_M.gguf", "gemma-3-4b-it-Q4_K_M.gguf")) {
            for (String suffix : List.of("", ".part", ".import")) {
                File file = new File(directory, name + suffix);
                if (file.isFile()) files.add(file);
            }
        }
        addPack(files, root, GEMMA, "translategemma-4b-it.Q4_K_M.gguf");
        addPack(files, root, HY, "HY-MT1.5-1.8B-Q4_K_M.gguf");
        return files;
    }

    static long bytes(File root) {
        long total = 0;
        for (File file : files(root)) total += file.length();
        return total;
    }

    static void delete(File root) throws IOException {
        for (File file : files(root)) Files.deleteIfExists(file.toPath());
    }
}
