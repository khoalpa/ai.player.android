package com.aiplayer.android;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.UnknownHostException;
import java.util.List;
import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class PublicVideoHttp {
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(host -> {
                List<InetAddress> addresses = Dns.SYSTEM.lookup(host);
                for (InetAddress address : addresses) {
                    if (!isPublic(address)) {
                        throw new UnknownHostException(UiText.label("player.public_host_required"));
                    }
                }
                return addresses;
            })
            .followRedirects(false)
            .addInterceptor(chain -> {
                var url = chain.request().url();
                if (!url.isHttps()) {
                    throw new IOException(UiText.label("player.https_required"));
                }
                String host = url.host();
                // Some HTTP transports skip their DNS hook for literal addresses.
                if ((host.indexOf(':') >= 0 || host.matches("[0-9.]+"))
                        && !isPublic(InetAddress.getByName(host))) {
                    throw new UnknownHostException(UiText.label("player.public_host_required"));
                }
                return chain.proceed(chain.request());
            })
            .build();
    private static final OkHttpClient STREAM_CLIENT = streamingClient();

    static final class RangeUnsupportedException extends IOException {}

    private PublicVideoHttp() {}

    static OkHttpClient client() {
        return CLIENT;
    }

    static OkHttpClient streamClient() {
        return STREAM_CLIENT;
    }

    private static OkHttpClient streamingClient() {
        OkHttpClient.Builder builder = CLIENT.newBuilder();
        builder.interceptors().add(0, chain -> {
            Request request = chain.request();
            for (int redirects = 0; ; redirects++) {
                Response response = chain.proceed(request);
                int status = response.code();
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
                    String range = request.header("Range");
                    if (status == 200 && range != null && !range.startsWith("bytes=0-")) {
                        response.close();
                        throw new RangeUnsupportedException();
                    }
                    return response;
                }
                response.body().close();
                if (redirects >= VideoUrlPolicy.MAX_REDIRECTS) {
                    throw new IOException(UiText.label("player.too_many_redirects"));
                }
                try {
                    var target = VideoUrlPolicy.redirect(request.url().url(), response.header("Location"));
                    request = request.newBuilder().url(target).build();
                } catch (IllegalArgumentException invalid) {
                    throw new IOException(invalid.getMessage(), invalid);
                }
            }
        });
        return builder.build();
    }

    static boolean isPublic(InetAddress address) {
        byte[] bytes = address.getAddress();
        int first = bytes[0] & 255;
        int second = bytes[1] & 255;
        int third = bytes[2] & 255;
        if (bytes.length == 16) {
            // Accept global unicast only. Exclude special-purpose and IPv4 tunneling ranges.
            return (first & 0xe0) == 0x20
                    && !(first == 0x20 && second == 1 && third < 2)
                    && !(first == 0x20 && second == 1 && third == 0x0d && (bytes[3] & 255) == 0xb8)
                    && !(first == 0x20 && second == 2)
                    && !(first == 0x3f && second == 0xff && (third & 0xf0) == 0);
        }
        return first > 0 && first < 224
                && !address.isLoopbackAddress() && !address.isLinkLocalAddress() && !address.isSiteLocalAddress()
                && !(first == 100 && second >= 64 && second <= 127)
                && !(first == 192 && second == 0 && (third == 0 || third == 2))
                && !(first == 192 && second == 88 && third == 99)
                && !(first == 198 && (second == 18 || second == 19 || (second == 51 && third == 100)))
                && !(first == 203 && second == 0 && third == 113);
    }
}
