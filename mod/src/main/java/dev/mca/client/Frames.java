package dev.mca.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** What the agent sees: the client's framebuffer, as PNG (for the model) or JPEG (for the timelapse). */
public final class Frames {
    private Frames() {}

    /** Grab the current frame (HUD included), scaled to at most maxWidth. Call from any thread. */
    public static byte[] png(int maxWidth) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        CompletableFuture<byte[]> fut = new CompletableFuture<>();
        mc.execute(() -> {
            try {
                Screenshot.takeScreenshot(mc.getMainRenderTarget(), img -> {
                    try {
                        NativeImage out = img;
                        if (maxWidth > 0 && img.getWidth() > maxWidth) {
                            int h = Math.max(1, img.getHeight() * maxWidth / img.getWidth());
                            out = new NativeImage(maxWidth, h, false);
                            img.resizeSubRectTo(0, 0, img.getWidth(), img.getHeight(), out);
                            img.close();
                        }
                        Path tmp = Files.createTempFile("mca-frame", ".png");
                        out.writeToFile(tmp);
                        out.close();
                        byte[] b = Files.readAllBytes(tmp);
                        Files.deleteIfExists(tmp);
                        fut.complete(b);
                    } catch (Throwable t) { fut.completeExceptionally(t); }
                });
            } catch (Throwable t) { fut.completeExceptionally(t); }
        });
        return fut.get(10, TimeUnit.SECONDS);
    }

    public static byte[] jpeg(byte[] png, float quality) throws Exception {
        BufferedImage src = ImageIO.read(new ByteArrayInputStream(png));
        BufferedImage rgb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        rgb.getGraphics().drawImage(src, 0, 0, null);
        ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(quality);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(bos)) {
            w.setOutput(ios);
            w.write(null, new IIOImage(rgb, null, null), p);
        }
        w.dispose();
        return bos.toByteArray();
    }
}
