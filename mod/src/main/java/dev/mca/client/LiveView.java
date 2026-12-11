package dev.mca.client;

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

    static final String PAGE = """
            <!doctype html><meta name=viewport content="width=device-width"><title>Golem · Live view</title>
            <style>body{margin:0;background:#14171c;color:#f1f4eb;font:13px ui-monospace,monospace}
            img{display:block;width:100%;height:72vh;object-fit:contain;background:#000;image-rendering:pixelated}
            header{display:flex;align-items:center;gap:10px;padding:6px 10px;background:#263932}
            b{color:#98efbb}#s{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}pre{margin:0;padding:8px 10px;height:calc(28vh - 30px);overflow:auto;white-space:pre-wrap}</style>
            <img src=stream onerror="setTimeout(()=>this.src='stream?'+Date.now(),2000)"><header>
            <svg width="16" height="16" viewBox="0 0 64 64" fill="#f1f4eb" aria-hidden="true">
            <path d="M32 1 57 14.5 45 21 32 14 16 23V43L32 52 49 43V36L32 45 21 39 60 18V48L32 63 4 48V16Z"/>
            </svg><b>Golem</b><span id=s>connecting</span></header><pre id=l></pre>
            <script>setInterval(()=>fetch('status').then(r=>r.text()).then(t=>{const a=t.split('\\n');s.textContent=a.shift();l.textContent=a.reverse().join('\\n')}).catch(()=>s.textContent='offline'),1000)</script>
            """;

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
            HttpServer http = HttpServer.create(new InetSocketAddress(addr.substring(0, colon), Integer.parseInt(addr.substring(colon + 1))), 16);
            http.setExecutor(Executors.newCachedThreadPool(r -> daemon(r, "mca-view")));
            http.createContext("/", LiveView::page);
            http.createContext("/stream", LiveView::stream);
            http.createContext("/status", LiveView::statusText);
            http.start();
            ScheduledExecutorService tick = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "mca-view-capture"));
            tick.scheduleAtFixedRate(() -> { try { capture(); } catch (Throwable t) { warn(t); inFlight.set(false); } }, 0, 1000 / fps, TimeUnit.MILLISECONDS);
            McaMod.LOG.info("live view on http://{}/", addr);
        } catch (Exception e) {
            McaMod.LOG.error("could not start the live view on {}", addr, e);
        }
    }

    static void page(HttpExchange x) throws IOException {
        if (!x.getRequestURI().getPath().equals("/")) { x.sendResponseHeaders(404, -1); x.close(); return; }
        byte[] b = PAGE.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        x.sendResponseHeaders(200, b.length);
        try (OutputStream o = x.getResponseBody()) { o.write(b); }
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
        StringBuilder sb = new StringBuilder(status());
        Path file = Paths.get(McaMod.env("MCA_LOG_DIR", "agent-logs")).resolve("progress.log");
        if (Files.exists(file)) {
            List<String> all = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (String l : all.subList(Math.max(0, all.size() - 40), all.size())) sb.append('\n').append(l);
        }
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
