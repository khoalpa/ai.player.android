package com.aiplayer.android;

final class ModelListOrder {
    private ModelListOrder() {}

    static int rank(boolean active, boolean preferred, boolean ready) {
        if (active) return 0;
        if (!ready) return 3;
        return preferred ? 1 : 2;
    }
}
