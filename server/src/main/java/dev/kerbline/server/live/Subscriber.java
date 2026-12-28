package dev.kerbline.server.live;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Somebody who watches. Each has a thread and a queue, so a slow one does not hold up the others. */
final class Subscriber {

    /** How many messages may wait. Whoever is behind more than that is sent away and starts anew. */
    private static final int WAITING = 64;

    private static final int QUIET_SECONDS = 15;

    /**
     * A message.
     *
     * @param name of the event
     * @param json already written, because everybody gets the same
     */
    record Message(String name, String json) {}

    private final SseEmitter emitter = new SseEmitter(0L);
    private final BlockingQueue<Message> queue = new ArrayBlockingQueue<>(WAITING);
    private final Runnable leave;
    private volatile boolean isOver;

    /** @param leave called once the subscriber has gone */
    Subscriber(Runnable leave) {
        this.leave = leave;
        emitter.onCompletion(this::end);
        emitter.onError(_ -> end());
    }

    SseEmitter start() {
        Thread.ofVirtual().name("subscriber").start(this::run);
        return emitter;
    }

    void send(Message message) {
        if (!queue.offer(message)) {
            end();
        }
    }

    void end() {
        isOver = true;
    }

    boolean isOver() {
        return isOver;
    }

    private void run() {
        try {
            int quiet = 0;
            while (!isOver) {
                Message next = queue.poll(1, TimeUnit.SECONDS);
                if (next != null) {
                    emitter.send(SseEmitter.event().name(next.name()).data(next.json(), MediaType.APPLICATION_JSON));
                    quiet = 0;
                } else if (++quiet >= QUIET_SECONDS) {
                    // So that proxies keep the connection, and a lost one is noticed.
                    emitter.send(SseEmitter.event().comment(""));
                    quiet = 0;
                }
            }
            emitter.complete();
        } catch (IOException | IllegalStateException _) {
            // Gone.
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } finally {
            isOver = true;
            leave.run();
        }
    }
}
