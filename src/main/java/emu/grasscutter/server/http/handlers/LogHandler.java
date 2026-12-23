package emu.grasscutter.server.http.handlers;

import static emu.grasscutter.config.Configuration.DISPATCH_INFO;

import emu.grasscutter.Grasscutter;
import emu.grasscutter.Grasscutter.ServerDebugMode;
import emu.grasscutter.server.http.Router;
import io.javalin.config.RoutesConfig;
import io.javalin.http.ContentType;
import io.javalin.http.Context;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPInputStream;

/**
 * Handles client telemetry, log, and crash upload endpoints.
 *
 * <p>Jetty 12 closes an HTTP/1.1 connection whenever a handler commits a response without
 * consuming the request body, and closing a Windows loopback socket with unread payload bytes in
 * flight can trigger TCP RSTs, {@code TIME_WAIT} exhaustion, and client retry storms. Always drain
 * the request stream cleanly and return JSON so persistent connections stay reusable.
 */
public final class LogHandler implements Router {
    private static final String OK_RESPONSE = "{\"code\":0}";
    private static final int DRAIN_BUFFER_SIZE = 4096;
    private static final int MAX_DRAIN_BYTES = 4 * 1024 * 1024;
    private static final int MAX_DEBUG_CAPTURE_BYTES = 8 * 1024;
    private static final int MAX_DEBUG_SNIPPET_CHARS = 512;
    private static final long DEBUG_LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(10);

    private static final AtomicLong lastDebugLogNanos = new AtomicLong(0L);
    private static final AtomicLong suppressedDebugLogs = new AtomicLong(0L);

    /**
     * Drains any unread HTTP request body into a small reusable buffer up to {@link
     * #MAX_DRAIN_BYTES} so Jetty 12 can keep HTTP/1.1 connections alive cleanly.
     */
    public static long drainRequestBody(Context ctx) {
        return drainRequestBody(ctx, null);
    }

    static long drainRequestBody(Context ctx, ByteArrayOutputStream sampleCapture) {
        long total = 0L;
        try {
            InputStream in = ctx.bodyInputStream();
            if (in == null) {
                return 0L;
            }
            byte[] buf = new byte[DRAIN_BUFFER_SIZE];
            while (total < MAX_DRAIN_BYTES) {
                int toRead = (int) Math.min(buf.length, MAX_DRAIN_BYTES - total);
                int n = in.read(buf, 0, toRead);
                if (n < 0) {
                    break;
                }
                if (n == 0) {
                    break;
                }
                if (sampleCapture != null && sampleCapture.size() < MAX_DEBUG_CAPTURE_BYTES) {
                    int take = Math.min(n, MAX_DEBUG_CAPTURE_BYTES - sampleCapture.size());
                    sampleCapture.write(buf, 0, take);
                }
                total += n;
            }
        } catch (IOException ignored) {
            // Best-effort drain: client may have already closed or sent a truncated upload.
        }
        return total;
    }

    private static boolean shouldLogDiagnosticSample() {
        var logger = Grasscutter.getLogger();
        return logger != null
                && (logger.isDebugEnabled() || DISPATCH_INFO.logRequests == ServerDebugMode.ALL);
    }

    static String decodeDebugSnippet(byte[] raw, String contentEncoding) {
        if (raw == null || raw.length == 0) {
            return "";
        }
        byte[] decoded = raw;
        boolean gzip =
                (contentEncoding != null && contentEncoding.toLowerCase().contains("gzip"))
                        || (raw.length >= 2 && raw[0] == (byte) 0x1f && raw[1] == (byte) 0x8b);
        if (gzip) {
            try (var gis = new GZIPInputStream(new ByteArrayInputStream(raw));
                    var out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[1024];
                int n;
                while (out.size() < MAX_DEBUG_CAPTURE_BYTES && (n = gis.read(buf)) > 0) {
                    out.write(buf, 0, Math.min(n, MAX_DEBUG_CAPTURE_BYTES - out.size()));
                }
                decoded = out.toByteArray();
            } catch (IOException ignored) {
                // Sample may be truncated mid-stream or not valid gzip; fall back to raw preview.
            }
        }
        String text = new String(decoded, StandardCharsets.UTF_8);
        StringBuilder sanitized = new StringBuilder(Math.min(text.length(), MAX_DEBUG_SNIPPET_CHARS));
        for (int i = 0; i < text.length() && sanitized.length() < MAX_DEBUG_SNIPPET_CHARS; i++) {
            char c = text.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                sanitized.append(' ');
            } else if (c >= 0x20 && c != 0x7f) {
                sanitized.append(c);
            }
        }
        return sanitized.toString().trim();
    }

    private static void log(Context ctx) {
        boolean captureSample = false;
        long now = 0L;
        if (shouldLogDiagnosticSample()) {
            now = System.nanoTime();
            long prev = lastDebugLogNanos.get();
            if (prev == 0L || now - prev >= DEBUG_LOG_INTERVAL_NANOS) {
                if (lastDebugLogNanos.compareAndSet(prev, now)) {
                    captureSample = true;
                } else {
                    suppressedDebugLogs.incrementAndGet();
                }
            } else {
                suppressedDebugLogs.incrementAndGet();
            }
        }

        ByteArrayOutputStream sample = captureSample ? new ByteArrayOutputStream(512) : null;
        long drainedBytes = drainRequestBody(ctx, sample);

        if (captureSample && sample != null) {
            long skipped = suppressedDebugLogs.getAndSet(0L);
            String snippet = decodeDebugSnippet(sample.toByteArray(), ctx.header("Content-Encoding"));
            Grasscutter.getLogger()
                    .debug(
                            "[ClientLog] {} {} bytes={} suppressed={} sample={}",
                            ctx.method(),
                            ctx.path(),
                            drainedBytes,
                            skipped,
                            snippet);
        }

        ctx.status(200).contentType(ContentType.APPLICATION_JSON).result(OK_RESPONSE);
    }

    @Override
    public void applyRoutes(RoutesConfig routes) {
        // overseauspider.yuanshen.com / osuspider.yuanshen.com
        this.allRoutes(routes, "/log", LogHandler::log);
        this.allRoutes(routes, "/log/batch", LogHandler::log);
        // ys-log-upload-os.hoyoverse.com / log-upload-os.mihoyo.com / log-upload.mihoyo.com
        this.allRoutes(routes, "/crash/dataUpload", LogHandler::log);
        this.allRoutes(routes, "/ys_custom/dataUpload", LogHandler::log);
        this.allRoutes(routes, "/client/event/dataUpload", LogHandler::log);
        this.allRoutes(routes, "/common/h5log/log/batch", LogHandler::log);
        this.allRoutes(routes, "/perf/dataUpload", LogHandler::log);
    }
}
