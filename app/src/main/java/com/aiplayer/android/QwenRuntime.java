package com.aiplayer.android;

/** Separates the mandatory CPU runtime from the optional Vulkan backend. */
final class QwenRuntime {
    enum Failure { NONE, NATIVE_LIBRARY, JNI }

    static final class Status {
        final Failure failure;
        final boolean vulkan;

        Status(Failure failure, boolean vulkan) {
            this.failure = failure;
            this.vulkan = vulkan;
        }

        boolean cpuAvailable() { return failure == Failure.NONE; }
    }

    interface Loader { void load(); }
    interface VulkanProbe { boolean available(); }

    static Status probe(Loader loader, VulkanProbe vulkanProbe) {
        try {
            loader.load();
        } catch (LinkageError error) {
            return new Status(Failure.NATIVE_LIBRARY, false);
        }
        try {
            // Calling a JNI method after load proves that Java and the native runtime agree.
            return new Status(Failure.NONE, vulkanProbe.available());
        } catch (LinkageError error) {
            return new Status(Failure.JNI, false);
        }
    }

    private QwenRuntime() {}
}
