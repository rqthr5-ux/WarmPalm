package cn.rq.warmpalm;

/** A row of a softly lit amber backdrop. Input time is elapsed seconds from the first frame. */
final class AmberField {
    private AmberField() {}

    private static double glow(double d) {
        double f = 1.0 / (1.0 + d * d);
        return f * f;
    }

    private static double satin(double d, double spread) {
        double fold = glow((d - 0.045) * spread);
        double rim = glow(d * 70.0) + 0.45 * glow((d + 0.025) * 32.0);
        return 0.68 * fold + 0.39 * glow((d - 0.12) * 4.4) - 0.56 * rim;
    }

    static void drawRow(int[] argb, int width, int height, int row, double seconds) {
        // Computing the silhouettes once per scanline keeps the pixel loop allocation-free.
        double y = (row + 0.5) / height;
        double drift = Math.sin(seconds * 0.37 + 3.2 * y);
        double turn = Math.cos(seconds * 0.29 - 4.0 * y);
        double left = 0.10 + 0.23 * Math.cos(y * 7.7 + 0.34 * drift)
                - 0.12 * Math.sin(y * 13.0 - 0.54 * turn);
        double right = 0.93 + 0.21 * Math.cos(y * 8.3 + 0.51 * turn)
                + 0.09 * Math.sin(y * 12.0 - 0.62 * drift);
        double sweep = 0.43 + (y - 0.58) * 4.1 + 0.24 * drift + 0.05 * turn;
        double light = 0.27 + 0.24 * turn;
        double fade = 0.48 + 0.52 * glow((y - 0.42) * 3.3);
        int start = row * width;
        for (int col = 0; col < width; col++) {
            double x = (col + 0.5) / width;
            double a = satin(left - x, 7.0 + drift);
            double b = satin(x - right, 8.0 - turn);
            double c = satin((x - sweep) * 0.42, 6.5 + drift);
            double haze = glow((x - light) * 1.8);
            double amber = Math.max(0, Math.min(1, fade * (0.82 * a + 0.88 * b + 0.44 * c)));
            double blush = glow((x - right - 0.15) * 4.0) * fade;
            int green = (int) (251.5 - 35 * amber - 18 * blush - 4 * haze);
            int blue = (int) (241.5 - 90 * amber - 9 * blush - 13 * haze);
            argb[start + col] = 0xffff0000 | (green << 8) | blue;
        }
    }
}
