package cn.rq.warmpalm;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;

/** Plain JDK test. Optionally write a contact sheet to the supplied PNG path. */
public final class AmberFieldTest {
    private static final int WIDTH = 180, HEIGHT = 360;

    private static int[] draw(double seconds) {
        int[] pixels = new int[WIDTH * HEIGHT];
        for (int y = HEIGHT - 1; y >= 0; y--) {
            AmberField.drawRow(pixels, WIDTH, HEIGHT, y, seconds);
        }
        return pixels;
    }

    private static double channel(int value) {
        double c = (value & 255) / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double luminance(int color) {
        return 0.2126 * channel(color >> 16) + 0.7152 * channel(color >> 8)
                + 0.0722 * channel(color);
    }

    private static void verifyFrame(FramePainter frame, double seconds) {
        int[] reference = new int[frame.pixels.length];
        for (int y = 0; y < frame.height; y++) {
            AmberField.drawRow(reference, frame.width, frame.height, y, seconds);
        }
        if (!Arrays.equals(frame.pixels, reference)) throw new AssertionError("Torn or missing rows");
    }

    private static void checkPainter(boolean detail, int cores) throws Exception {
        try (FramePainter frame = new FramePainter(detail, cores)) {
            if (frame.width != (detail ? 720 : 360) || frame.height != frame.width * 2) {
                throw new AssertionError("Wrong render dimensions");
            }
            if (frame.drawSlice(0, () -> false)) throw new AssertionError("Cancelled frame");
            AtomicInteger bands = new AtomicInteger(11);
            if (frame.drawSlice(1, () -> bands.getAndDecrement() > 0)) {
                throw new AssertionError("Published partial frame");
            }
            if (!frame.drawSlice(2, () -> true)) throw new AssertionError("Incomplete frame");
            verifyFrame(frame, 1);
            if (!frame.drawSlice(3, () -> true)) throw new AssertionError("Frame did not reset");
            verifyFrame(frame, 3);
        }
    }

    public static void main(String[] args) throws Exception {
        checkPainter(false, 8);
        checkPainter(true, 1);
        checkPainter(true, 8);
        int[] pixels = new int[35];
        AmberField.drawRow(pixels, 7, 5, 2, 0);
        for (int i = 0; i < pixels.length; i++) {
            if ((pixels[i] != 0) != (i / 7 == 2)) throw new AssertionError("Wrong scanline");
        }
        int[] first = draw(0);
        if (!Arrays.equals(first, draw(0))) throw new AssertionError("Nondeterministic frame");
        BufferedImage sheet = new BufferedImage(WIDTH * 3, HEIGHT, BufferedImage.TYPE_INT_RGB);
        double lowest = 1.0;
        int changed = 0;
        for (int i = 0; i < 12; i++) {
            int[] frame = draw(i * 3.0);
            if (i < 3) sheet.setRGB(WIDTH * i, 0, WIDTH, HEIGHT, frame, 0, WIDTH);
            for (int j = 0; j < frame.length; j++) {
                int c = frame[j];
                if ((c >>> 16) != 0xffff || (c & 255) > ((c >> 8) & 255)) {
                    throw new AssertionError("Invalid color");
                }
                lowest = Math.min(lowest, luminance(c));
                if (i == 1 && c != first[j]) changed++;
            }
        }
        double contrast = (lowest + 0.05) / (luminance(0x30251e) + 0.05);
        if (contrast < 8 || changed < first.length / 4) throw new AssertionError("Contrast or motion");
        if (args.length > 0) ImageIO.write(sheet, "png", new File(args[0]));
        System.out.printf("AmberField PASS. Dark ink contrast %.2f, %d changed pixels.%n", contrast, changed);
    }
}
