package dev.cloudflight;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/** Enforce the encoded response limit on Java 21 as well as Java 25. */
final class BoundedBodyHandler {
    private BoundedBodyHandler() {}
    static HttpResponse.BodyHandler<byte[]> bytes(long maximum) {
        return bytes(maximum,"云仓响应过大");
    }
    static HttpResponse.BodyHandler<byte[]> bytes(long maximum,String message) {
        if (maximum < 0) throw new IllegalArgumentException("Negative response limit");
        return response -> new HttpResponse.BodySubscriber<byte[]>() {
            private final HttpResponse.BodySubscriber<byte[]> body = HttpResponse.BodySubscribers.ofByteArray();
            private Flow.Subscription subscription;
            private long received;
            private boolean done;
            public CompletionStage<byte[]> getBody() { return body.getBody(); }
            public void onSubscribe(Flow.Subscription value) { subscription = value; body.onSubscribe(value); }
            public void onNext(List<ByteBuffer> buffers) {
                if (done) return;
                for (ByteBuffer buffer : buffers) {
                    received += buffer.remaining();
                    if (received > maximum) {
                        done = true; subscription.cancel(); body.onError(new IOException(message)); return;
                    }
                }
                body.onNext(buffers);
            }
            public void onError(Throwable error) { if (!done) { done = true; body.onError(error); } }
            public void onComplete() { if (!done) { done = true; body.onComplete(); } }
        };
    }
}
