package dev.mcs.bridge.legacy;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Java 8 IPC client for the MCS bridge protocol.
 *
 * <p>The modern modules use {@code java.nio.channels.SocketChannel} with
 * {@code StandardProtocolFamily.UNIX}, which only exists from Java 16. Forge
 * 1.7.10 / 1.12.2 run on Java 8, so this client reaches the same private
 * newline-delimited-JSON Unix-domain socket through libc via JNA (see
 * {@link LegacyUnixSocket}). The protocol is identical to the modern client:
 * hello/hello_ack negotiation, periodic telemetry snapshots, and
 * command/complete request dispatch.</p>
 *
 * <p>This class does not reference any JNA type, so it links and initializes
 * before the JNA-backed transport is loaded. Its static initializer exposes the
 * mod jar to the system classloader so Forge's excluded {@code com.sun.jna.}
 * package can be resolved (see {@link LegacyUnixSocket} for why).</p>
 */
public final class LegacyIpcClient implements AutoCloseable {
    public static final int MAX_FRAME = 1024 * 1024;
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();

    static {
        // Forge's LaunchClassLoader permanently excludes the package
        // "com.sun.jna." and delegates it to the system classloader, which does
        // not ship JNA. Expose this mod jar to the system classloader so that
        // delegated lookup resolves JNA (whose JNI native library is bound to
        // the com.sun.jna.Native class name, so it cannot simply be relocated).
        // On Java 9+ the system classloader is not a URLClassLoader and this is
        // a no-op; those runtimes use the modern Java 16 Unix-socket transport.
        try {
            ClassLoader system = ClassLoader.getSystemClassLoader();
            if (system instanceof java.net.URLClassLoader) {
                // Forge loads mod classes through a nested jar: URL, so the code
                // source location is "jar:file:/.../mod.jar!/path/Class.class".
                // Extract the underlying file: URL of the jar itself.
                java.net.URL location = LegacyIpcClient.class.getProtectionDomain().getCodeSource().getLocation();
                String text = location.toString();
                if (text.startsWith("jar:") && text.indexOf("!/") > 4) {
                    location = new java.net.URL(text.substring(4, text.indexOf("!/")));
                }
                java.lang.reflect.Method addUrl = java.net.URLClassLoader.class
                        .getDeclaredMethod("addURL", java.net.URL.class);
                addUrl.setAccessible(true);
                addUrl.invoke(system, location);
            }
        } catch (Throwable ignored) {
            // Best effort; a JNA failure below surfaces a clear error.
        }
    }

    public final class Session {
        private volatile OutputStream out;
        private final java.util.concurrent.ArrayBlockingQueue<JsonObject> events =
                new java.util.concurrent.ArrayBlockingQueue<JsonObject>(64);
        private volatile boolean negotiated;
        private volatile boolean valid = true;

        public boolean active() {
            return running && valid && negotiated && current == this;
        }

        public void send(JsonObject message) {
            if (!active()) return;
            OutputStream stream = out;
            if (stream == null) {
                invalidate();
                return;
            }
            try {
                byte[] bytes = encode(message);
                synchronized (this) {
                    stream.write(bytes);
                    stream.flush();
                }
            } catch (IOException e) {
                invalidate();
            }
        }

        private void invalidate() {
            valid = false;
        }
    }

    private final String path;
    private final JsonObject hello;
    private final BiConsumer<Session, JsonObject> handler;
    private final Supplier<JsonObject> telemetry;
    private volatile boolean running = true;
    private volatile Session current;
    private volatile long telemetryIntervalNanos = 3_000_000_000L;
    private final Thread thread;

    public LegacyIpcClient(String path, JsonObject hello, BiConsumer<Session, JsonObject> handler,
                           Supplier<JsonObject> telemetry) {
        this.path = path;
        this.hello = hello;
        this.handler = handler;
        this.telemetry = telemetry;
        this.thread = new Thread(new Runnable() {
            public void run() {
                LegacyIpcClient.this.run();
            }
        }, "mcs-bridge-ipc");
        this.thread.setDaemon(true);
    }

    /** Nonblocking producer; the telemetry worker writes event frames, not the game thread. */
    public void sendEvent(JsonObject event) {
        Session session = current;
        if (session != null && session.active()) session.events.offer(event);
    }

    public void start() {
        thread.start();
    }

    public long telemetryIntervalNanos() {
        return telemetryIntervalNanos;
    }

    private void run() {
        long backoff = 250;
        while (running) {
            long started = System.nanoTime();
            try {
                connect();
            } catch (Exception ignored) {
                // The backend may be absent during startup; retry with backoff.
            } finally {
                Session session = current;
                if (session != null) session.invalidate();
                current = null;
            }
            if (!running) break;
            if (System.nanoTime() - started > 30_000_000_000L) backoff = 250;
            try {
                Thread.sleep(backoff);
            } catch (InterruptedException ignored) {
                // Loop condition handles shutdown.
            }
            backoff = Math.min(10_000, backoff * 2);
        }
    }

    private void connect() throws IOException {
        Session session = new Session();
        current = session;
        LegacyUnixSocket socket = LegacyUnixSocket.open(path);
        session.out = socket.out;
        OutputStream out = socket.out;
        out.write(encode(hello));
        out.flush();

        startTelemetry(session);

        BufferedReader reader = new BufferedReader(new InputStreamReader(socket.in, StandardCharsets.UTF_8), 8192);
        String line;
        while (running && session.valid && (line = reader.readLine()) != null) {
            if (line.length() > MAX_FRAME) throw new IOException("frame exceeds 1 MiB");
            JsonObject message;
            try {
                // JsonParser.parse(String) rather than the static parseString():
                // legacy Forge runtimes ship an older gson (2.8.x) without it.
                message = new JsonParser().parse(line).getAsJsonObject();
            } catch (RuntimeException e) {
                throw new IOException("invalid JSON", e);
            }
            if (!session.negotiated) {
                negotiate(session, message);
            } else {
                handler.accept(session, message);
            }
        }
        if (running && session.valid) throw new IOException("EOF");
    }

    private void negotiate(Session session, JsonObject message) throws IOException {
        if (!"hello_ack".equals(string(message, "type"))
                || !message.has("protocol") || !message.get("protocol").isJsonPrimitive()
                || !message.get("protocol").getAsJsonPrimitive().isNumber()
                || !"1".equals(message.get("protocol").getAsString())
                || !message.has("run_id") || !message.get("run_id").isJsonPrimitive()
                || !message.get("run_id").getAsJsonPrimitive().isString()
                || !hello.get("run_id").getAsString().equals(message.get("run_id").getAsString())
                || (message.has("success") && !message.get("success").getAsBoolean())) {
            throw new IOException("hello negotiation rejected");
        }
        long intervalMs = 3000;
        if (message.has("telemetry_interval_ms")) {
            JsonElement interval = message.get("telemetry_interval_ms");
            if (!interval.isJsonPrimitive() || !interval.getAsJsonPrimitive().isNumber()
                    || !interval.getAsString().matches("[0-9]{1,5}")) {
                throw new IOException("invalid telemetry interval");
            }
            intervalMs = interval.getAsLong();
            if (intervalMs < 100 || intervalMs > 60000) throw new IOException("unsupported telemetry interval");
        }
        telemetryIntervalNanos = intervalMs * 1_000_000L;
        session.negotiated = true;
    }

    private void startTelemetry(final Session session) {
        Thread telemetryThread = new Thread(new Runnable() {
            private long next = System.nanoTime();

            public void run() {
                while (running && session.valid && current == session) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!session.negotiated) continue;
                    // Drain at most one bounded batch; a flood cannot grow memory unboundedly.
                    for (int i = 0; i < 64 && session.active(); i++) {
                        JsonObject event = session.events.poll();
                        if (event == null) break;
                        session.send(event);
                    }
                    long now = System.nanoTime();
                    if (now < next) continue;
                    next = now + telemetryIntervalNanos;
                    JsonObject snapshot = telemetry.get();
                    if (snapshot != null) session.send(snapshot);
                }
            }
        }, "mcs-bridge-telemetry");
        telemetryThread.setDaemon(true);
        telemetryThread.start();
    }

    public static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static byte[] encode(JsonObject object) throws IOException {
        byte[] bytes = JSON.toJson(object).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_FRAME) throw new IOException("frame exceeds 1 MiB");
        byte[] result = new byte[bytes.length + 1];
        System.arraycopy(bytes, 0, result, 0, bytes.length);
        result[bytes.length] = (byte) '\n';
        return result;
    }

    @Override
    public void close() {
        running = false;
        Session session = current;
        if (session != null) session.invalidate();
        thread.interrupt();
    }
}
