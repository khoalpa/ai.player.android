package com.aiplayer.android;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UiTextTest {
    @Test
    public void transientStatusDoesNotDependOnRenderedLanguage() {
        String message = UiText.brief(UiText.label("task.stopped"));
        assertTrue(UiText.isBrief(message));
        assertEquals("Stopped", UiText.render(message, key -> "Stopped"));
        assertEquals("Đã dừng", UiText.render(message, key -> "Đã dừng"));
        assertFalse(UiText.isBrief("Đã dừng"));
    }

    @Test
    public void nestedFailurePreservesTechnicalDetails() {
        String detail = "[A0002] $5 \\ relative/path\n詳細";
        String message = UiText.label("outer", "detail", UiText.label("inner", "code", detail));
        assertEquals("Error: Code " + detail,
                UiText.render(message, key -> key.equals("outer") ? "Error: {detail}" : "Code {code}"));
    }

    @Test
    public void telegramSavePolicyUsesCodesInsteadOfDisplayText() {
        assertTrue(TelegramSessionClient.isSavePermissionError(TelegramSessionClient.SAVE_RESTRICTED));
        assertTrue(TelegramSessionClient.isSavePermissionError(TelegramSessionClient.SAVE_PERMISSION_UNVERIFIED));
        assertFalse(TelegramSessionClient.isSavePermissionError("Bài đăng hạn chế lưu hoặc xuất video"));
        assertFalse(TelegramSessionClient.isSavePermissionError("The post restricts saving or exporting video."));
        assertFalse(TelegramSessionClient.isSavePermissionError(null));
    }
}
