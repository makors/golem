package dev.mca.client;

import com.google.gson.JsonObject;
import com.google.gson.Gson;
import java.util.LinkedHashMap;
import com.mojang.blaze3d.platform.NativeImage;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.mca.McaMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A read-only live view for people: the agent's screen as an MJPEG stream, plus its status and progress log
 * as plain text polled every second, on MCA_VIEW_ADDR (default 127.0.0.1:8101). Frames are only captured while someone watches.
 */
final class LiveView {
    private LiveView() {}

    // Only this client session's last 120 timelapse frames are accessible over HTTP.
    private static final LinkedHashMap<Long, byte[]> history = new LinkedHashMap<>();
    private static final Gson JSON = new Gson();
    private static volatile boolean enabled;

    static synchronized void remember(byte[] jpeg) {
        if (!enabled) return;
        history.put(System.currentTimeMillis(), jpeg);
        if (history.size() > 120) history.pollFirstEntry();
    }

    static final AtomicInteger viewers = new AtomicInteger();
    static final AtomicBoolean inFlight = new AtomicBoolean();
    static final Object lock = new Object();
    static volatile byte[] latest;
    static volatile long seq;
    static final ExecutorService encoder = Executors.newSingleThreadExecutor(r -> daemon(r, "mca-view-encode"));

    static Thread daemon(Runnable r, String name) { Thread t = new Thread(r, name); t.setDaemon(true); return t; }

    static void start() {
        String addr = McaMod.env("MCA_VIEW_ADDR", "127.0.0.1:8101");
        if (addr.isEmpty() || addr.equals("off")) return;
        int fps = Math.max(1, Math.min(30, Integer.parseInt(McaMod.env("MCA_VIEW_FPS", "15"))));
        try {
            int colon = addr.lastIndexOf(':');
            if (colon < 0 || !List.of("127.0.0.1", "localhost").contains(addr.substring(0, colon))) {
                throw new IllegalArgumentException("Use 127.0.0.1:PORT for the local viewer");
            }
            HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(addr.substring(colon + 1))), 16);
            http.setExecutor(Executors.newCachedThreadPool(r -> daemon(r, "mca-view")));
            http.createContext("/", LiveView::serve);
            http.start();
            enabled = true;
            ScheduledExecutorService tick = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "mca-view-capture"));
            tick.scheduleAtFixedRate(() -> { try { capture(); } catch (Throwable t) { warn(t); inFlight.set(false); } }, 0, 1000 / fps, TimeUnit.MILLISECONDS);
            McaMod.LOG.info("live view on http://{}/", addr);
        } catch (Exception e) {
            McaMod.LOG.error("could not start the live view on {}", addr, e);
        }
    }

    static void serve(HttpExchange x) throws IOException {
        // A local reverse proxy can reach loopback too. Do not serve forwarded requests.
        var headers = x.getRequestHeaders();
        String host = headers.getFirst("Host");
        int port = x.getLocalAddress().getPort();
        if (!(("127.0.0.1:" + port).equals(host) || ("localhost:" + port).equalsIgnoreCase(host))
                || headers.containsKey("Forwarded") || headers.containsKey("X-Forwarded-For")
                || headers.containsKey("X-Forwarded-Host") || headers.containsKey("Tailscale-User-Login")) {
            x.sendResponseHeaders(403, -1);
            x.close();
            return;
        }
        x.getResponseHeaders().set("Cross-Origin-Resource-Policy", "same-origin");
        x.getResponseHeaders().set("X-Frame-Options", "DENY");
        String path = x.getRequestURI().getPath();
        switch (path) {
            case "/stream" -> stream(x);
            case "/status" -> statusText(x);
            case "/session" -> session(x);
            default -> {
                if (path.startsWith("/history/")) historyFrame(x);
                else page(x);
            }
        }
    }

    static void send(HttpExchange x, String type, byte[] body) throws IOException {
        if (body == null) { x.sendResponseHeaders(404, -1); x.close(); return; }
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.sendResponseHeaders(200, body.length);
        try (OutputStream o = x.getResponseBody()) { o.write(body); }
    }

    static void page(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        String type = switch (path) {
            case "/" -> "text/html; charset=utf-8";
            case "/logo.svg", "/wordmark.svg" -> "image/svg+xml";
            case "/geist.woff2" -> "font/woff2";
            default -> null;
        };
        if (type == null) { send(x, null, null); return; }
        try (var in = LiveView.class.getResourceAsStream("/watch" + (path.equals("/") ? "/index.html" : path))) {
            send(x, type, in == null ? null : in.readAllBytes());
        }
    }

    static void historyFrame(HttpExchange x) throws IOException {
        byte[] frame = null;
        try {
            long id = Long.parseLong(x.getRequestURI().getPath().substring("/history/".length()));
            synchronized (LiveView.class) { frame = history.get(id); }
        } catch (NumberFormatException ignored) {}
        send(x, "image/jpeg", frame);
    }

    static void session(HttpExchange x) throws IOException {
        JsonObject data;
        try {
            data = ClientMod.bridge.onServer(() -> {
                JsonObject state = new JsonObject();
                state.addProperty("name", ClientMod.bot.name);
                Minecraft mc = Minecraft.getInstance();
                LocalPlayer p = mc.player;
                if (p != null && mc.level != null) {
                    long t = mc.level.getDayTime();
                    state.addProperty("day", t / 24000 + 1);
                    state.addProperty("time", String.format("%02d:%02d", (t / 1000 + 6) % 24, (t % 1000) * 60 / 1000));
                    state.addProperty("health", Math.ceil(p.getHealth()));
                    state.addProperty("food", p.getFoodData().getFoodLevel());
                    state.addProperty("pos", p.blockPosition().toShortString());
                    state.addProperty("frozen", mc.level.tickRateManager().isFrozen());
                    state.addProperty("dead", p.isDeadOrDying());
                    var bot = ClientMod.bot;
                    state.addProperty("activity", switch (bot.owner) {
                        case SCRIPT -> bot.script == null ? "Running script" : bot.script.name;
                        case MANUAL -> "Manual control";
                        default -> "Waiting for a script";
                    });
                }
                state.addProperty("action", ClientMod.bot.lastAction);
                return state;
            });
        } catch (Exception e) { x.sendResponseHeaders(503, -1); x.close(); return; }
        synchronized (LiveView.class) { data.add("frames", JSON.toJsonTree(history.keySet())); }
        data.add("events", JSON.toJsonTree(progress()));
        send(x, "application/json", JSON.toJson(data).getBytes(StandardCharsets.UTF_8));
    }

    static List<String> progress() throws IOException {
        Path file = Paths.get(McaMod.env("MCA_LOG_DIR", "agent-logs")).resolve("progress.log");
        if (!Files.exists(file)) return List.of();
        // Bound polling cost even after a long game.
        try (var f = new java.io.RandomAccessFile(file.toFile(), "r")) {
            long length = f.length();
            long offset = Math.max(0, length - 32768);
            f.seek(offset);
            byte[] bytes = new byte[(int) (length - offset)];
            f.readFully(bytes);
            var lines = new String(bytes, StandardCharsets.UTF_8).lines().skip(offset > 0 ? 1 : 0).toList();
            return lines.subList(Math.max(0, lines.size() - 40), lines.size());
        }
    }

    /** Grab the framebuffer on the render thread, convert there (cheap), JPEG-encode on another thread. */
    static void capture() {
        if (viewers.get() == 0 || !inFlight.compareAndSet(false, true)) return;
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            try {
                Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
                    try {
                        BufferedImage bi = toImage(img);
                        encoder.execute(() -> {
                            try { publish(jpeg(bi, 0.75f)); } catch (Throwable t) { warn(t); } finally { inFlight.set(false); }
                        });
                    } catch (Throwable t) { warn(t); inFlight.set(false); } finally { img.close(); }
                });
            } catch (Throwable t) { warn(t); inFlight.set(false); }
        });
    }

    static int warnings;
    static void warn(Throwable t) { if (warnings++ < 5) McaMod.LOG.warn("live view frame failed", t); }

    static BufferedImage toImage(NativeImage img) {
        int w = img.getWidth(), h = img.getHeight();
        BufferedImage bi = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            for (int xx = 0; xx < w; xx++) row[xx] = img.getPixel(xx, y);
            bi.setRGB(0, y, w, 1, row, 0, w);
        }
        return bi;
    }

    static byte[] jpeg(BufferedImage img, float quality) throws IOException {
        ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(quality);
        ByteArrayOutputStream bos = new ByteArrayOutputStream(64 * 1024);
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(bos)) {
            w.setOutput(ios);
            w.write(null, new IIOImage(img, null, null), p);
        }
        w.dispose();
        return bos.toByteArray();
    }

    static void publish(byte[] b) {
        synchronized (lock) { latest = b; seq++; lock.notifyAll(); }
    }

    /** MJPEG: each new frame as one part of a multipart/x-mixed-replace response; any <img> plays it. */
    static void stream(HttpExchange x) throws IOException {
        x.getResponseHeaders().set("Content-Type", "multipart/x-mixed-replace; boundary=frame");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(200, 0);
        viewers.incrementAndGet();
        long seen = 0;   // seq 0 = no frame yet
        try (OutputStream o = x.getResponseBody()) {
            while (true) {
                byte[] b;
                synchronized (lock) {
                    if (seq == seen) lock.wait(2000);
                    if (seq == seen) continue;   // no new frame yet (the window may be minimised); keep waiting
                    seen = seq; b = latest;
                }
                o.write(("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: " + b.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                o.write(b);
                o.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                o.flush();
            }
        } catch (IOException | InterruptedException ignored) {
        } finally {
            viewers.decrementAndGet();
            x.close();
        }
    }

    /** Plain text: the status line, then the last 40 progress-log lines (oldest first). Polled by the page every second. */
    static void statusText(HttpExchange x) throws IOException {
        StringBuilder sb = new StringBuilder(ClientMod.bridge.onServer(LiveView::status));
        for (String line : progress()) sb.append('\n').append(line);
        byte[] b = sb.toString().getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(200, b.length);
        try (OutputStream o = x.getResponseBody()) { o.write(b); }
    }

    static String status() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return "not in the world (joining...)";
        long t = mc.level.getDayTime();
        long day = t / 24000 + 1, tod = t % 24000;
        int hh = (int) ((tod / 1000 + 6) % 24), mm = (int) (tod % 1000 * 60 / 1000);
        ClientBot b = ClientMod.bot;
        String who = switch (b.owner) {
            case SCRIPT -> "script " + (b.script == null ? "?" : b.script.name);
            case MANUAL -> "manual control";
            default -> "thinking";
        };
        return String.format("day %d %02d:%02d  |  health %.0f  food %d  |  %d %d %d  |  %s%s  |  %d fps",
                day, hh, mm, p.getHealth(), p.getFoodData().getFoodLevel(),
                p.blockPosition().getX(), p.blockPosition().getY(), p.blockPosition().getZ(),
                who, mc.level.tickRateManager().isFrozen() ? " (world frozen)" : "", mc.getFps());
    }
}
