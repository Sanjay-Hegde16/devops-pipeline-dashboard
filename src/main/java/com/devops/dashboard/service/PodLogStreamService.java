package com.devops.dashboard.service;

import com.devops.dashboard.k8s.ClusterClient;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Follows a pod's log and pushes each line to the browser, the equivalent of
 * {@code kubectl logs -f} in the dashboard.
 *
 * <p>Server-Sent Events are used rather than WebSockets: the traffic only goes
 * one way, and an {@code EventSource} reconnects by itself. Each stream holds a
 * thread blocked on the Kubernetes connection, so the number of concurrent
 * streams is capped and every stream is closed when the browser goes away.</p>
 *
 * <p>Events sent: {@code line} for each log line, {@code error} when the cluster
 * refuses, {@code end} when the log finishes (the pod exited or was deleted).</p>
 */
@Service
public class PodLogStreamService {

    private static final Logger log = LoggerFactory.getLogger(PodLogStreamService.class);

    private static final long HEARTBEAT_SECONDS = 15;

    @Value("${k8s.log-stream-max:16}")
    private int maxConcurrentStreams;

    @Value("${k8s.log-stream-timeout-minutes:30}")
    private long streamTimeoutMinutes;

    private final ExecutorService readers =
            Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "pod-log-reader");
                thread.setDaemon(true);
                return thread;
            });

    /**
     * More than one thread on purpose: a heartbeat writes to a viewer's socket,
     * and one stalled viewer must not hold up the heartbeats that keep everybody
     * else's stream from being closed by a proxy.
     */
    private final ScheduledExecutorService heartbeats =
            Executors.newScheduledThreadPool(2, runnable -> {
                Thread thread = new Thread(runnable, "pod-log-heartbeat");
                thread.setDaemon(true);
                return thread;
            });

    private final AtomicInteger active = new AtomicInteger();

    /**
     * Opens a following log stream.
     *
     * @param tailLines how much history to send before following; 0 uses the default
     */
    public SseEmitter stream(ClusterClient cluster, String namespace, String podName,
                             String container, int tailLines) {
        SseEmitter emitter = new SseEmitter(TimeUnit.MINUTES.toMillis(Math.max(1, streamTimeoutMinutes)));

        if (cluster == null || !cluster.isConnected()) {
            String reason = cluster == null ? "No cluster is connected." : cluster.getConnectionError();
            closeWith(emitter, "error", "Live logs need a cluster connection. " + reason);
            return emitter;
        }
        if (active.incrementAndGet() > Math.max(1, maxConcurrentStreams)) {
            active.decrementAndGet();
            closeWith(emitter, "error", "Too many log streams are open on this server. "
                    + "Close one and try again.");
            return emitter;
        }

        AtomicBoolean open = new AtomicBoolean(true);
        AtomicReference<InputStream> body = new AtomicReference<>();
        AtomicReference<Future<?>> reading = new AtomicReference<>();
        AtomicReference<ScheduledFuture<?>> beating = new AtomicReference<>();
        // The reader thread and the heartbeat both write to this emitter.
        Object sendLock = new Object();

        // The browser closing the page, or the emitter timing out, must free the
        // thread and the connection to the API server.
        Runnable shutdown = () -> {
            open.set(false);
            InputStream stream = body.getAndSet(null);
            if (stream != null) {
                try {
                    // Closing is what unblocks a reader waiting on the socket.
                    stream.close();
                } catch (IOException ignored) {
                    // the connection is going away regardless
                }
            }
            ScheduledFuture<?> heartbeat = beating.getAndSet(null);
            if (heartbeat != null) {
                heartbeat.cancel(false);
            }
            Future<?> task = reading.getAndSet(null);
            if (task != null) {
                // Covers the case where the API server accepted the connection and
                // then never answered: without this the thread and its slot leak.
                task.cancel(true);
            }
        };
        emitter.onCompletion(shutdown);
        emitter.onTimeout(shutdown);
        emitter.onError(error -> shutdown.run());

        beating.set(heartbeats.scheduleAtFixedRate(() -> {
            if (!open.get()) {
                return;
            }
            try {
                // A comment keeps proxies from closing a quiet stream.
                synchronized (sendLock) {
                    emitter.send(SseEmitter.event().comment("keep-alive"));
                }
            } catch (Exception e) {
                open.set(false);
            }
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS));

        reading.set(readers.submit(() -> {
            try {
                HttpResponse<InputStream> response =
                        cluster.openLogStream(namespace, podName, container, tailLines);
                body.set(response.body());

                if (response.statusCode() / 100 != 2) {
                    synchronized (sendLock) {
                        emitter.send(SseEmitter.event().name("error")
                                .data(describeFailure(response.statusCode(), response.body(), podName)));
                    }
                    return;
                }

                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                    String line;
                    while (open.get() && (line = reader.readLine()) != null) {
                        // An empty log line would produce an empty SSE payload.
                        synchronized (sendLock) {
                            emitter.send(SseEmitter.event().name("line").data(line.isEmpty() ? " " : line));
                        }
                    }
                }
                if (open.get()) {
                    synchronized (sendLock) {
                        emitter.send(SseEmitter.event().name("end")
                                .data("Log stream ended for " + podName + "."));
                    }
                }
            } catch (IOException e) {
                // Normal when the viewer navigates away mid-stream.
                log.debug("Log stream for {} closed: {}", podName, e.getMessage());
            } catch (Exception e) {
                log.debug("Log stream for {} failed: {}", podName, e.getMessage());
                trySend(emitter, sendLock, "error", "Could not follow logs for " + podName + ": "
                        + (e.getMessage() == null ? e.toString() : e.getMessage()));
            } finally {
                active.decrementAndGet();
                open.set(false);
                InputStream stream = body.getAndSet(null);
                if (stream != null) {
                    try {
                        stream.close();
                    } catch (IOException ignored) {
                        // closing on the way out
                    }
                }
                ScheduledFuture<?> heartbeat = beating.getAndSet(null);
                if (heartbeat != null) {
                    heartbeat.cancel(false);
                }
                reading.set(null);
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // already completed
                }
            }
        }));

        return emitter;
    }

    /** Kubernetes explains refusals in the body, which is more useful than the status alone. */
    private String describeFailure(int status, InputStream body, String podName) {
        String detail = "";
        try {
            if (body != null) {
                byte[] bytes = body.readAllBytes();
                detail = new String(bytes, StandardCharsets.UTF_8).trim();
                if (detail.length() > 400) {
                    detail = detail.substring(0, 400) + "…";
                }
            }
        } catch (Exception ignored) {
            // the status is enough
        }
        String message = "The cluster answered " + status + " for the logs of " + podName + ".";
        if (status == 403) {
            message += " The token is not allowed to read pod logs: grant it 'pods/log' with a Role.";
        } else if (status == 404) {
            message += " The pod may have been replaced during a rollout.";
        }
        return detail.isEmpty() ? message : message + " " + detail;
    }

    private void closeWith(SseEmitter emitter, String event, String message) {
        trySend(emitter, new Object(), event, message);
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // nothing to do
        }
    }

    private void trySend(SseEmitter emitter, Object sendLock, String event, String message) {
        try {
            synchronized (sendLock) {
                emitter.send(SseEmitter.event().name(event).data(message));
            }
        } catch (Exception ignored) {
            // the browser is gone
        }
    }

    @PreDestroy
    void stop() {
        readers.shutdownNow();
        heartbeats.shutdownNow();
    }
}
