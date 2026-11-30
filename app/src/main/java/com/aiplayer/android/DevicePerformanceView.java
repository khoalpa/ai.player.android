package com.aiplayer.android;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import android.os.Debug;
import android.os.Process;
import android.os.SystemClock;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

final class DevicePerformanceView extends LinearLayout {
    private static final long INTERVAL_MS = 2000;
    private static final int CHART_POINTS = 31;
    private static final String UNAVAILABLE = "—";
    private static final String OTHER = "Hệ thống và ứng dụng khác";
    private final AppSettings settings;
    private final Supplier<VideoSession.QwenRun> lastRun;
    private final ActivityManager activityManager;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable tick = this::sample;
    private final Metric cpu, gpu, ram;
    private final TextView hardware, qwen;
    private final RamBar ramBar;
    private final LinearLayout details;
    private final Trend cpuTrend, ramTrend;
    private boolean attachedVisible, allowed, sampling, closed;
    private int generation;
    private long lastCpuMs, lastSampleMs;
    private long[] lastSystemCpu;
    private int lastCores;
    private VideoSession.QwenRun displayedRun;
    // Accessed only by the sampling worker.
    private String gpuName;
    private boolean vulkanAvailable;
    private boolean systemCpuReadable = true;

    DevicePerformanceView(Context context, AppSettings settings, Supplier<VideoSession.QwenRun> lastRun) {
        super(context);
        this.settings = settings;
        this.lastRun = lastRun;
        activityManager = context.getSystemService(ActivityManager.class);
        setOrientation(VERTICAL);
        setPadding(dp(14), dp(6), dp(14), dp(12));
        android.graphics.drawable.GradientDrawable surface = new android.graphics.drawable.GradientDrawable();
        surface.setColor(PlayerAppearance.color(context, android.R.attr.colorBackgroundFloating));
        surface.setCornerRadius(dp(14));
        setBackground(surface);

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        addView(header, new LayoutParams(-1, -2));
        TextView title = label("Hiệu năng thiết bị", 16, true);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title, new LayoutParams(0, -2, 1));
        Button toggle = new Button(context);
        toggle.setAllCaps(false);
        toggle.setText("Chi tiết");
        PlayerAppearance.styleButton(toggle, PlayerAppearance.ButtonRole.UTILITY, settings);
        toggle.setMinHeight(dp(48));
        toggle.setMinimumHeight(dp(48));
        header.addView(toggle);

        cpu = new Metric("CPU", "Đang đo");
        gpu = new Metric("GPU", UNAVAILABLE);
        gpu.info = "Đang nhận diện GPU";
        ram = new Metric("RAM", "Đang đo");
        ramBar = new RamBar();
        LayoutParams barParams = new LayoutParams(-1, dp(6));
        barParams.leftMargin = dp(48);
        barParams.bottomMargin = dp(6);
        addView(ramBar, barParams);
        ramBar.setVisibility(GONE);

        details = new LinearLayout(context);
        details.setOrientation(VERTICAL);
        details.setVisibility(GONE);
        addView(details, new LayoutParams(-1, -2));
        renderMetrics();
        hardware = label("", 12, false);
        details.addView(hardware);
        cpuTrend = addTrend("CPU của AI Player · 60 giây", R.attr.playerCpuTrend, 3);
        ramTrend = addTrend("RAM khả dụng · 60 giây", R.attr.playerIconSuccess, 2);
        qwen = label("Chưa có lượt dịch Qwen trong phiên này", 12, false);
        qwen.setPadding(0, dp(8), 0, 0);
        details.addView(qwen);
        toggle.setOnClickListener(view -> {
            boolean expand = details.getVisibility() == GONE;
            details.setVisibility(expand ? VISIBLE : GONE);
            toggle.setText(expand ? "Thu gọn" : "Chi tiết");
            renderMetrics();
            if (expand) showLastRun();
        });
    }

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        attachedVisible = isVisible;
        updateSampling();
    }

    void setSamplingAllowed(boolean allowed) {
        this.allowed = allowed;
        updateSampling();
    }

    private void updateSampling() {
        boolean active = attachedVisible && allowed;
        if (closed || sampling == active) return;
        sampling = active;
        generation++;
        removeCallbacks(tick);
        lastSampleMs = 0;
        lastSystemCpu = null;
        cpuTrend.clear();
        ramTrend.clear();
        if (sampling) {
            cpu.update("Đang đo", UNAVAILABLE, UNAVAILABLE);
            renderMetrics();
            showLastRun();
            post(tick);
        }
    }

    void close() {
        closed = true;
        removeCallbacks(tick);
        worker.shutdownNow();
    }

    private void sample() {
        if (closed || !sampling) return;
        int request = generation;
        worker.execute(() -> {
            if (gpuName == null) {
                try {
                    gpuName = readGpuName();
                } catch (RuntimeException error) {
                    gpuName = "Không đọc được tên GPU";
                    android.util.Log.w("DevicePerformance", "GPU renderer query failed", error);
                }
                vulkanAvailable = ContextModelStore.supported() && ContextTranslationClient.isGpuAvailable();
            }
            long now = SystemClock.elapsedRealtime();
            long cpuMs = Process.getElapsedCpuTime();
            int cores = Runtime.getRuntime().availableProcessors();
            long[] systemCpu = readSystemCpu();
            ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
            if (activityManager != null) activityManager.getMemoryInfo(memory);
            long appBytes = Debug.getPss() * 1024L;
            post(() -> {
                if (closed || !sampling || generation != request) return;
                renderSample(now, cpuMs, cores, systemCpu, memory, appBytes);
                showLastRun();
                postDelayed(tick, INTERVAL_MS);
            });
        });
    }

    private void renderSample(long now, long cpuMs, int cores, long[] systemCpu,
                              ActivityManager.MemoryInfo memory, long appBytes) {
        if (lastSampleMs != 0 && now > lastSampleMs && cores > 0 && cores == lastCores) {
            float load = clamp((cpuMs - lastCpuMs) / ((now - lastSampleMs) * (float) cores));
            float idle = systemIdleFraction(lastSystemCpu, systemCpu);
            // Process CPU time and system counters have different sampling granularity.
            boolean consistent = idle >= 0f && load + idle <= 1.01f;
            cpu.update(percent(load),
                    consistent ? percent(Math.max(0f, 1f - idle - load)) : UNAVAILABLE,
                    consistent ? percent(idle) : UNAVAILABLE);
            cpuTrend.add(load);
        } else {
            cpu.update("Đang đo", UNAVAILABLE, UNAVAILABLE);
        }
        lastSampleMs = now;
        lastCpuMs = cpuMs;
        lastCores = cores;
        lastSystemCpu = systemCpu;
        gpu.info = gpuName + (vulkanAvailable ? " · Vulkan cho Qwen khả dụng" : " · Vulkan cho Qwen không khả dụng");
        renderRam(memory, appBytes);
        renderMetrics();
        String chip = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "";
        String cpuInfo = cores + " lõi CPU khả dụng";
        hardware.setText(chip.isEmpty() || Build.UNKNOWN.equalsIgnoreCase(chip) ? cpuInfo : chip + " · " + cpuInfo);
    }

    private void renderRam(ActivityManager.MemoryInfo memory, long appBytes) {
        long total = memory.totalMem;
        long available = memory.availMem;
        boolean hasMemory = total > 0 && available >= 0 && available <= total;
        boolean hasPss = appBytes > 0;
        boolean hasEstimate = hasMemory && hasPss && appBytes <= total - available;
        String app = hasPss ? (hasMemory ? memoryShare(appBytes, total) : formatBytes(appBytes))
                + " (PSS)" : UNAVAILABLE;
        String other = hasEstimate ? "≈" + memoryShare(total - available - appBytes, total) : UNAVAILABLE;
        ram.update(app, other, hasMemory ? memoryShare(available, total) : UNAVAILABLE);
        if (hasMemory) ramTrend.add(available / (float) total);
        ramBar.setVisibility(hasEstimate ? VISIBLE : GONE);
        if (hasEstimate) ramBar.update(appBytes / (float) total, available / (float) total);
    }

    private String memoryShare(long bytes, long total) {
        return percent(bytes / (float) total) + " (" + formatBytes(bytes) + ")";
    }

    private static String percent(float fraction) {
        return String.format(Locale.getDefault(), "%.0f%%", fraction * 100);
    }

    private void renderMetrics() {
        boolean expanded = details.getVisibility() == VISIBLE;
        cpu.render(expanded);
        gpu.render(expanded);
        ram.render(expanded);
    }

    // Some Android builds restrict the system-wide counters for ordinary apps.
    private long[] readSystemCpu() {
        if (!systemCpuReadable) return null;
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/stat"))) {
            String line = reader.readLine();
            if (line == null) return null;
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 5 || !"cpu".equals(fields[0])) return null;
            long total = 0;
            // Guest time is already included in user and nice.
            for (int i = 1; i < Math.min(fields.length, 9); i++) {
                total += Long.parseLong(fields[i]);
            }
            long idle = Long.parseLong(fields[4]);
            if (fields.length > 5) idle += Long.parseLong(fields[5]);
            return new long[]{total, idle};
        } catch (IOException | SecurityException error) {
            systemCpuReadable = false;
            return null;
        } catch (NumberFormatException error) {
            return null;
        }
    }

    private static float systemIdleFraction(long[] previous, long[] current) {
        if (previous == null || current == null) return -1f;
        long total = current[0] - previous[0];
        long idle = current[1] - previous[1];
        return total > 0 && idle >= 0 && idle <= total ? idle / (float) total : -1f;
    }

    private void showLastRun() {
        VideoSession.QwenRun run = lastRun.get();
        if (run == displayedRun) return;
        displayedRun = run;
        if (run == null) {
            qwen.setText("Chưa có lượt dịch Qwen trong phiên này");
            return;
        }
        qwen.setText("Lượt dịch Qwen gần nhất\n" + run.processor + " · "
                + SavedVideosDialog.formatPosition(run.elapsedMs) + " · " + run.cues + " câu");
    }

    private final class Metric extends LinearLayout {
        private final TextView value;
        private String app, other = UNAVAILABLE, available = UNAVAILABLE;
        private String info;

        Metric(String name, String initial) {
            super(DevicePerformanceView.this.getContext());
            app = initial;
            setPadding(0, dp(4), 0, dp(4));
            addView(label(name, 13, true), new LayoutParams(dp(48), -2));
            value = label("", 13, false);
            addView(value, new LayoutParams(0, -2, 1));
            DevicePerformanceView.this.addView(this, new LayoutParams(-1, -2));
        }

        void update(String app, String other, String available) {
            this.app = app;
            this.other = other;
            this.available = available;
        }

        void render(boolean expanded) {
            StringBuilder text = new StringBuilder();
            appendMetric(text, "AI Player", app, expanded);
            appendMetric(text, OTHER, other, expanded);
            appendMetric(text, "Khả dụng", available, expanded);
            if (info != null) {
                if (text.length() > 0) text.append('\n');
                text.append(info);
            }
            setVisibility(text.length() == 0 ? GONE : VISIBLE);
            value.setText(text);
        }

        private void appendMetric(StringBuilder text, String name, String reading, boolean expanded) {
            if (!expanded && UNAVAILABLE.equals(reading)) return;
            if (text.length() > 0) text.append('\n');
            text.append(name).append(" · ").append(reading);
        }
    }

    private Trend addTrend(String name, int colorAttr, int markerRadiusDp) {
        TextView heading = label(name, 12, true);
        heading.setPadding(0, dp(8), 0, 0);
        details.addView(heading);
        Trend trend = new Trend(PlayerAppearance.color(getContext(), colorAttr), dp(markerRadiusDp));
        details.addView(trend, new LayoutParams(-1, dp(42)));
        return trend;
    }

    private TextView label(String text, int size, boolean bold) {
        TextView label = new TextView(getContext());
        label.setText(text);
        label.setTextSize(settings.textSize(size));
        if (bold) label.setTypeface(null, Typeface.BOLD);
        return label;
    }

    private String formatBytes(long bytes) {
        return Formatter.formatShortFileSize(getContext(), bytes);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private static String readGpuName() {
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, null, 0, null, 0)) {
            return "Không đọc được tên GPU";
        }
        EGLContext context = EGL14.EGL_NO_CONTEXT;
        EGLSurface surface = EGL14.EGL_NO_SURFACE;
        try {
            EGLConfig[] configs = new EGLConfig[1];
            int[] count = new int[1];
            int[] configAttrs = {EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE};
            if (EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, count, 0) && count[0] > 0) {
                context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                        new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
                surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                        new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
                if (context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE
                        && EGL14.eglMakeCurrent(display, surface, surface, context)) {
                    String renderer = GLES20.glGetString(GLES20.GL_RENDERER);
                    if (renderer != null && !renderer.trim().isEmpty()) return renderer;
                }
            }
            return "Không đọc được tên GPU";
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglTerminate(display);
            EGL14.eglReleaseThread();
        }
    }

    private final class RamBar extends View {
        private final Paint paint = new Paint();
        private final int appColor, otherColor, availableColor;
        private float app, available;

        RamBar() {
            super(DevicePerformanceView.this.getContext());
            appColor = PlayerAppearance.color(getContext(), R.attr.playerCpuTrend);
            otherColor = PlayerAppearance.color(getContext(), android.R.attr.textColorSecondary);
            availableColor = PlayerAppearance.color(getContext(), R.attr.playerIconSuccess);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void update(float app, float available) {
            this.app = app;
            this.available = available;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float appEnd = getWidth() * app;
            float otherEnd = getWidth() * (1f - available);
            paint.setColor(appColor);
            canvas.drawRect(0, 0, appEnd, getHeight(), paint);
            paint.setColor(otherColor);
            canvas.drawRect(appEnd, 0, otherEnd, getHeight(), paint);
            paint.setColor(availableColor);
            canvas.drawRect(otherEnd, 0, getWidth(), getHeight(), paint);
        }
    }

    private final class Trend extends View {
        private final float[] values = new float[CHART_POINTS];
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int color, grid, markerRadius;
        private int next, count;

        Trend(int color, int markerRadius) {
            super(DevicePerformanceView.this.getContext());
            this.color = color;
            this.markerRadius = markerRadius;
            grid = PlayerAppearance.color(getContext(), android.R.attr.textColorSecondary);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void add(float value) {
            values[next] = value;
            next = (next + 1) % values.length;
            count = Math.min(count + 1, values.length);
            if (isShown()) invalidate();
        }

        void clear() {
            count = 0;
            next = 0;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float top = dp(4), bottom = getHeight() - dp(4);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(grid);
            paint.setAlpha(45);
            canvas.drawLine(0, top, getWidth(), top, paint);
            canvas.drawLine(0, bottom, getWidth(), bottom, paint);
            if (count == 0) return;
            paint.setColor(color);
            paint.setStrokeWidth(dp(2));
            path.reset();
            float endX = getWidth() - markerRadius;
            float step = (endX - markerRadius) / (values.length - 1);
            float y = bottom;
            for (int i = 0; i < count; i++) {
                float x = endX - step * (count - 1 - i);
                int index = (next - count + i + values.length) % values.length;
                y = bottom - (bottom - top) * values[index];
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(endX, y, markerRadius, paint);
        }
    }
}
