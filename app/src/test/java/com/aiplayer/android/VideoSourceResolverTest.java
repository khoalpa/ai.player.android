package com.aiplayer.android;

import org.junit.Test;
import static org.junit.Assert.*;

public class VideoSourceResolverTest {
    @Test public void classifiesDirectVideo() throws Exception {
        assertEquals(VideoSourceResolver.Kind.DIRECT_FILE,
                VideoSourceResolver.classify("https://example.com/movie.mp4?token=x").kind);
    }
    @Test public void classifiesPublicTelegramPost() throws Exception {
        VideoSourceResolver.Source source = VideoSourceResolver.classify("https://t.me/xdcmdj/3076");
        assertEquals(VideoSourceResolver.Kind.TELEGRAM_PUBLIC_POST, source.kind);
        assertEquals("xdcmdj", source.channel);
        assertEquals("3076", source.postId);
        assertEquals("https://t.me/xdcmdj/3076?embed=1",
                VideoSourceResolver.publicTelegramEmbed(source).toExternalForm());
    }
    @Test public void classifiesTelegramPostsWithoutScheme() throws Exception {
        for (String host : new String[]{"t.me", "WWW.T.ME", "telegram.me"}) {
            VideoSourceResolver.Source source = VideoSourceResolver.classify(" " + host + "/xdcmdj/3076 ");
            assertEquals(VideoSourceResolver.Kind.TELEGRAM_PUBLIC_POST, source.kind);
            assertEquals("https://t.me/xdcmdj/3076?embed=1",
                    VideoSourceResolver.publicTelegramEmbed(source).toExternalForm());
        }
    }
    @Test public void doesNotAddSchemeToLookalikeDomain() throws Exception {
        assertThrows(java.net.MalformedURLException.class,
                () -> VideoSourceResolver.classify("t.me.example.com/xdcmdj/3076"));
    }
    @Test public void classifiesPrivateTelegramLinksWithoutPublicPreview() throws Exception {
        for (String link : new String[]{"https://t.me/c/123456/3076", "t.me/c/123456/42/3076?single"}) {
            VideoSourceResolver.Source source = VideoSourceResolver.classify(link);
            assertEquals(VideoSourceResolver.Kind.TELEGRAM_PRIVATE_POST, source.kind);
            assertThrows(IllegalArgumentException.class, () -> VideoSourceResolver.publicTelegramEmbed(source));
        }
        assertEquals(VideoSourceResolver.Kind.UNSUPPORTED_PAGE,
                VideoSourceResolver.classify("https://t.me/c/123456").kind);
    }
    @Test public void rejectsFakeTelegramDomain() throws Exception {
        assertEquals(VideoSourceResolver.Kind.DIRECT_FILE,
                VideoSourceResolver.classify("https://t.me.evil.example/xdcmdj/3076").kind);
    }
    @Test public void classifiesTelegramPreviewForPublicAndTdlibDownload() throws Exception {
        String link = "t.me/s/xdcmdj/3076?single";
        VideoSourceResolver.Source source = VideoSourceResolver.classify(link);
        assertEquals(VideoSourceResolver.Kind.TELEGRAM_PUBLIC_POST, source.kind);
        assertEquals("https://t.me/xdcmdj/3076?embed=1",
                VideoSourceResolver.publicTelegramEmbed(source).toExternalForm());
        assertEquals(3076L, TelegramMessageReference.fromUrl(link).messageId);
    }
    @Test public void classifiesDirectUrlWithoutExtension() throws Exception {
        assertEquals(VideoSourceResolver.Kind.DIRECT_FILE,
                VideoSourceResolver.classify("https://example.com/download?token=x").kind);
    }
    @Test public void savedVideoKeyMatchesBothTelegramPostForms() throws Exception {
        VideoSourceResolver.Source original = VideoSourceResolver.classify("t.me/ExampleChannel/3076");
        VideoSourceResolver.Source preview = VideoSourceResolver.classify("https://t.me/s/examplechannel/3076?single");
        assertEquals("examplechannel/3076", SavedVideoStore.telegramKey(original));
        assertEquals(SavedVideoStore.telegramKey(original), SavedVideoStore.telegramKey(preview));
        assertNull(SavedVideoStore.telegramKey(VideoSourceResolver.classify("https://example.com/video.mp4")));
    }
    @Test public void extractsNestedSourceWithoutExtension() throws Exception {
        assertEquals("https://cdn.example.com/get?id=1",
                VideoSourceResolver.extractPublicMediaUrl(
                        "<video><source src='https://cdn.example.com/get?id=1'></video>"));
    }
    @Test public void extractsVideoTag() throws Exception {
        assertEquals("https://cdn.example.com/video.mp4?token=1&x=2",
                VideoSourceResolver.extractPublicMediaUrl("<video controls src=\"https://cdn.example.com/video.mp4?token=1&amp;x=2\"></video>"));
    }
    @Test public void extractsTelegramWidgetVideoDiv() throws Exception {
        String html = "<div class=\"tgme_widget_message_video\" src=\"https://cdn.example.org/movie.mp4?x=1&amp;y=2\"></div>";
        assertEquals("https://cdn.example.org/movie.mp4?x=1&y=2",
                VideoSourceResolver.extractPublicMediaUrl(html));
    }
    @Test public void ignoresTelegramVideoThumbnail() throws Exception {
        String html = "<div class=\"tgme_widget_message_video_thumb\" src=\"https://cdn.example.org/thumb.jpg\"></div>";
        try {
            VideoSourceResolver.extractPublicMediaUrl(html);
            fail("Thumbnail is not a video");
        } catch (IllegalArgumentException expected) { /* expected */ }
    }
    @Test public void handlesLongMarkupWithAnUnclosedVideoElement() throws Exception {
        String html = "<div title='" + "text ".repeat(20_000) + "'></div>"
                + "<video><source src='https://cdn.example.org/movie.mp4?x=1&#38;y=2'>";
        assertEquals("https://cdn.example.org/movie.mp4?x=1&y=2",
                VideoSourceResolver.extractPublicMediaUrl(html));
    }
    @Test public void skipsThumbnailAndInvalidWidgetBeforeValidVideo() throws Exception {
        String html = "<div class='tgme_widget_message_video_thumb' src='https://cdn.example.org/thumb.jpg'></div>"
                + "<div class='tgme_widget_message_video' src='http://cdn.example.org/movie.mp4'></div>"
                + "<div class='widget tgme_widget_message_video' src='https://cdn.example.org/movie.mp4'></div>";
        assertEquals("https://cdn.example.org/movie.mp4",
                VideoSourceResolver.extractPublicMediaUrl(html));
    }
    @Test public void rejectsNonVideoPublicEmbed() throws Exception {
        try {
            VideoSourceResolver.extractPublicMediaUrl("<a href=\"https://example.com/video.mp4\">Download</a>");
            fail("Must not scrape arbitrary links");
        } catch (IllegalArgumentException expected) { /* expected */ }
    }
}
