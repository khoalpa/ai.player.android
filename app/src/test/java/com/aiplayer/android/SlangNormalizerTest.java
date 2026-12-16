package com.aiplayer.android;

import java.nio.file.Path;
import org.junit.Test;

public class SlangNormalizerTest {
    @Test public void validatePacksAndNormalization() throws Exception {
        SlangDictionaryChecks.verify(Path.of("src/main/assets/slang"));
    }
}
