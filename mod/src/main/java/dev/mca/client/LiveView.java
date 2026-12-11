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
import java.io.RandomAccessFile;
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
 * over server-sent events, on MCA_VIEW_ADDR (default 127.0.0.1:8101). Frames are only captured while someone watches.
 */
final class LiveView {
    private LiveView() {}

    static final String PAGE = """
            <!doctype html><meta name=viewport content="width=device-width"><title>minecraft-agent</title>
            <style>body{margin:0;background:#171718;color:#ccc;font:13px ui-monospace,monospace}
            img{display:block;width:100%;height:72vh;object-fit:contain;background:#000;image-rendering:pixelated}
            #s{padding:6px 10px;background:#2a2a2d;color:#fff}pre{margin:0;padding:8px 10px;height:calc(28vh - 30px);overflow:auto;white-space:pre-wrap}</style>
            <img src=stream onerror="setTimeout(()=>this.src='stream?'+Date.now(),2000)"><div id=s>connecting</div><pre id=l></pre>
            <script>const e=new EventSource('log');e.addEventListener('status',m=>s.textContent=m.data);e.onmessage=m=>l.prepend(m.data+'\\n')</script>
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
            http.createContext("/log", LiveView::log);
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

    /** Server-sent events: the last 30 progress lines, then new ones as they are written, and a status line every second. */
    static void log(HttpExchange x) throws IOException {
        x.getResponseHeaders().set("Content-Type", "text/event-stream");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(200, 0);
        Path file = Paths.get(McaMod.env("MCA_LOG_DIR", "agent-logs")).resolve("progress.log");
        try (OutputStream o = x.getResponseBody()) {
            long pos = 0;
            if (Files.exists(file)) {
                List<String> all = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (String l : all.subList(Math.max(0, all.size() - 30), all.size())) send(o, null, l);
                pos = Files.size(file);
            }
            while (true) {
                send(o, "status", status());
                if (Files.exists(file) && Files.size(file) > pos) {
                    try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "r")) {
                        f.seek(pos);
                        byte[] buf = new byte[(int) (f.length() - pos)];
                        f.readFully(buf);
                        pos = f.length();
                        for (String l : new String(buf, StandardCharsets.UTF_8).split("\n")) if (!l.isBlank()) send(o, null, l);
                    }
                } else if (Files.exists(file) && Files.size(file) < pos) pos = 0;   // the log was reset
                o.flush();
                Thread.sleep(1000);
            }
        } catch (IOException | InterruptedException ignored) {
        } finally {
            x.close();
        }
    }

    static void send(OutputStream o, String event, String data) throws IOException {
        String s = (event != null ? "event: " + event + "\n" : "") + "data: " + data.replace("\n", " ") + "\n\n";
        o.write(s.getBytes(StandardCharsets.UTF_8));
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
