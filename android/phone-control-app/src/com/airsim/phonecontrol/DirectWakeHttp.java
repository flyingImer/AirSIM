package com.airsim.phonecontrol;

import android.content.Context;
import android.net.http.HttpEngine;
import android.net.http.HttpException;
import android.net.http.UploadDataProvider;
import android.net.http.UploadDataSink;
import android.net.http.UrlRequest;
import android.net.http.UrlResponseInfo;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.function.IntConsumer;

/** API 34+. Only Apple endpoints and the prebuilt C2 payloads are accepted. */
final class DirectWakeHttp {
    private static final ScheduledExecutorService IO = Executors.newSingleThreadScheduledExecutor();
    private final HttpEngine engine;
    DirectWakeHttp(Context context) {
        engine = new HttpEngine.Builder(context).setEnableHttp2(true).setEnableQuic(false)
                .setEnableHttpCache(HttpEngine.Builder.HTTP_CACHE_DISABLED, 0).build();
    }

    private static final class Body extends UploadDataProvider {
        private final byte[] data;
        private int position;
        Body(String json) { data = json.getBytes(StandardCharsets.UTF_8); }
        @Override public long getLength() { return data.length; }
        @Override public void read(UploadDataSink sink, ByteBuffer buffer) {
            int n = Math.min(buffer.remaining(), data.length - position);
            buffer.put(data, position, n);
            position += n;
            sink.onReadSucceeded(false);
        }
        @Override public void rewind(UploadDataSink sink) { position = 0; sink.onRewindSucceeded(); }
    }

    private static final class Result implements UrlRequest.Callback {
        final IntConsumer done;
        ScheduledFuture<?> timer;
        int received;
        Result(IntConsumer done) { this.done = done; }
        private void finish(int code) {
            if (timer != null) timer.cancel(false);
            done.accept(code);
        }
        @Override public void onRedirectReceived(UrlRequest r, UrlResponseInfo i, String ignored) { r.cancel(); }
        @Override public void onResponseStarted(UrlRequest r, UrlResponseInfo info) {
            if (!"h2".equals(info.getNegotiatedProtocol())) { r.cancel(); return; }
            r.read(ByteBuffer.allocateDirect(1024));
        }
        @Override public void onReadCompleted(UrlRequest r, UrlResponseInfo info, ByteBuffer b) {
            received += b.position();
            if (received > 4096) { r.cancel(); return; }
            b.clear();
            r.read(b);
        }
        @Override public void onSucceeded(UrlRequest r, UrlResponseInfo info) { finish(info.getHttpStatusCode()); }
        @Override public void onFailed(UrlRequest r, UrlResponseInfo i, HttpException e) { finish(-1); }
        @Override public void onCanceled(UrlRequest r, UrlResponseInfo i) { finish(-2); }
    }

    Runnable send(DirectWake.Request data, String environment, String token, String jwt, IntConsumer done) {
        Result result = new Result(done);
        var builder = engine.newUrlRequestBuilder(DirectWake.destination(environment, token), IO, result)
                .setHttpMethod("POST").setCacheDisabled(true).setUploadDataProvider(new Body(data.json), IO);
        DirectWake.headers(data, jwt).forEach(builder::addHeader);
        UrlRequest request = builder.build();
        result.timer = IO.schedule(request::cancel, 8, java.util.concurrent.TimeUnit.SECONDS);
        request.start();
        return request::cancel;
    }
}
