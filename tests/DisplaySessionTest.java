package cn.rq.warmpalm;

/** Run as a plain Java program, without Android or a connected device. */
public final class DisplaySessionTest {
    private static int assertions;

    private static void check(boolean ok) {
        assertions++;
        if (!ok) throw new AssertionError("Check " + assertions + " failed");
    }

    private static void unsafe(Integer temp, Integer thermal, boolean unplugged,
                               boolean healthy, int percent) {
        DisplaySession s = new DisplaySession();
        String reason = DisplaySession.blocked(37, temp, thermal, unplugged, healthy, percent);
        check(reason != null && !reason.isEmpty());
        check(reason.equals(s.begin(0, 37, 1, temp, thermal, unplugged, healthy, percent)));
        check(!s.running() && s.summary().isEmpty());
        check(s.begin(0, 37, 1, 350, 0, true, true, 20) == null);
        check(reason.equals(s.update(1, temp, thermal, unplugged, healthy, percent)));
        check(!s.running() && s.remainingMs(1) == 0);
        check(s.update(2, 350, 0, true, true, 20) == null && !s.running());
    }

    private static void sensors() {
        for (Integer temp : new Integer[]{null, -501, 99, 370, 371, 1201}) {
            unsafe(temp, 0, true, true, 20);
        }
        for (Integer thermal : new Integer[]{null, -1, 1, 2, 3, 4, 5, 6, 7}) {
            unsafe(350, thermal, true, true, 20);
        }
        unsafe(350, 0, false, true, 20);
        unsafe(350, 0, true, false, 20);
        for (int percent : new int[]{-1, 0, 19, 101}) unsafe(350, 0, true, true, percent);
        check(DisplaySession.blocked(30, 100, 0, true, true, 20) == null);
        check(DisplaySession.blocked(37, 369, 0, true, true, 100) == null);
        check(DisplaySession.blocked(30, 300, 0, true, true, 20) != null);
    }

    private static void limits() {
        DisplaySession s = new DisplaySession();
        for (int limit : new int[]{29, 51, Integer.MAX_VALUE}) {
            check(s.begin(0, limit, 1, 200, 0, true, true, 50) != null);
        }
        check(s.begin(0, 50, 1, 500, 0, true, true, 50) != null);
        check(s.begin(0, 50, 1, 499, 0, true, true, 50) == null);
        check("电池已达到停止温度".equals(s.update(1, 500, 0, true, true, 50)));
        check(!s.running());
        check(s.begin(0, 50, 1, 370, 0, true, true, 50) == null);
        check(s.update(1, 389, 0, true, true, 50) == null);
        check("电池温度已上升 2°C".equals(s.update(2, 390, 0, true, true, 50)));
        check(!s.running());
    }

    private static void timing() {
        DisplaySession s = new DisplaySession();
        check(!s.running() && s.remainingMs(0) == 0 && s.summary().isEmpty());
        check(s.end("结束") == null && s.update(0, null, null, false, false, -1) == null);
        check(s.begin(-1, 37, 1, 300, 0, true, true, 50) != null);
        for (int minutes : new int[]{0, 31, Integer.MAX_VALUE}) {
            check(s.begin(0, 37, minutes, 300, 0, true, true, 50) != null);
        }
        check(!s.running());
        for (int minutes = 1; minutes <= 30; minutes++) {
            long start = 25_000_000_000L;
            long deadline = start + minutes * 60_000L;
            check(s.begin(start, 30, minutes, 299, 0, true, true, 20) == null);
            check(s.running() && s.remainingMs(start) == minutes * 60_000L);
            check(s.update(deadline - 1, 299, 0, true, true, 20) == null);
            check(s.begin(deadline - 1, 37, 5, 299, 0, true, true, 20) != null);
            check(s.remainingMs(deadline - 1) == 1);
            check(s.update(deadline, 299, 0, true, true, 20) != null);
            check(!s.running() && s.remainingMs(deadline) == 0);
        }
        check(s.begin(1, 37, 1, 300, 0, true, true, 20) == null);
        check(s.update(3, 300, 0, true, true, 20) == null);
        check(s.update(2, 300, 0, true, true, 20) != null && !s.running());
        check(s.begin(0, 37, 1, 300, 0, true, true, 20) == null);
        check(s.update(Long.MAX_VALUE, 300, 0, true, true, 20) != null && !s.running());
    }

    private static void drawing() {
        check(DrawingPace.requested(0) == null && DrawingPace.requested(21) == null && DrawingPace.requested(31) == null);
        for (int rate : new int[]{5, 10, 20}) {
            DrawingPace pace = DrawingPace.requested(rate);
            check(pace.intervalMs == 1000 / rate && pace.budgetMs == 20);
            check(pace.sleepMs(5) == pace.intervalMs - 5);
            check(pace.sleepMs(1000) == pace.intervalMs - pace.budgetMs);
            check(pace.adjust(300, 309) == pace);
            DrawingPace reduced = pace.adjust(300, 310);
            check(reduced.budgetMs == 10 && reduced.intervalMs >= 100);
            check(reduced.adjust(300, 300) == reduced);
            check(reduced.adjust(300, 311) == reduced);
        }
        DrawingPace detail = DrawingPace.requested(30);
        check(detail == DrawingPace.DETAIL);
        check(detail.intervalMs == 34 && detail.sleepMs(1000) == 14);
        check(detail.atElapsed(59_999) == detail);
        check(detail.atElapsed(60_000) == DrawingPace.HIGH);
        check(detail.atElapsed(60_001).adjust(345, 350) == DrawingPace.STANDARD);
        check(detail.adjust(350, 350) == DrawingPace.STANDARD);
        check(detail.adjust(349, 350).atElapsed(60_000) == DrawingPace.STANDARD);
        check(detail.adjust(300, 310).atElapsed(60_000) == DrawingPace.REDUCED);
        check(detail.adjust(300, 310).adjust(300, 300) == DrawingPace.REDUCED);
        check(DrawingPace.HIGH.adjust(350, 350) == DrawingPace.STANDARD);
        DrawingPace capped = DrawingPace.HIGH.adjust(349, 350);
        check(capped == DrawingPace.STANDARD && capped.adjust(349, 349) == capped);
        check(capped.adjust(349, 359) == DrawingPace.REDUCED);
    }

    private static void longSession() {
        DisplaySession s = new DisplaySession();
        check(s.begin(0, 50, 30, 310, 0, false, true, 80) != null);
        check(s.begin(0, 50, 30, 310, 0, true, true, 80) == null);
        check(s.update(600_000, 320, 0, true, true, 80) == null);
        check(s.remainingMs(600_000) == 1_200_000);
        check(s.update(600_001, 320, 0, false, true, 80) != null && !s.running());
        check(s.begin(0, 50, 30, 310, 0, true, true, 80) == null);
        check(s.update(900_000, 330, 0, true, true, 80) != null && !s.running());
        check(s.begin(0, 50, 30, 310, 0, true, true, 80) == null);
        check(s.update(600_000, 310, 1, true, true, 80) != null && !s.running());
    }

    private static void readings() {
        DisplaySession s = new DisplaySession();
        check(s.begin(0, 37, 5, 300, 0, true, true, 60) == null);
        check(s.update(1, 319, 0, true, true, 60) == null);
        check(s.update(2, 302, 0, true, true, 60) == null);
        String expected = "起始 30.0°C · 最高 31.9°C · 最后 30.2°C";
        check(expected.equals(s.summary()));
        check(s.update(3, null, 0, true, true, 60) != null);
        check(expected.equals(s.summary()));
        check(s.begin(100, 37, 1, 250, 0, true, true, 70) == null);
        check(s.update(101, 270, 0, true, true, 70) != null && !s.running());
        check("起始 25.0°C · 最高 27.0°C · 最后 27.0°C".equals(s.summary()));
        check(s.begin(102, 30, 1, 299, 0, true, true, 70) == null);
        check(s.update(103, 300, 0, true, true, 70) != null && !s.running());
        check(s.begin(104, 35, 1, 312, 0, true, true, 70) == null);
        check("用户停止".equals(s.end("用户停止")) && !s.running());
        check(s.end("重复停止") == null);
        check(s.begin(105, 35, 1, 312, 0, true, true, 70) == null);
        check(s.begin(106, 35, 1, 312, 0, false, true, 70) != null && !s.running());
    }

    public static void main(String[] args) {
        sensors();
        limits();
        timing();
        longSession();
        drawing();
        readings();
        System.out.println("DisplaySession PASS: " + assertions + " checks");
    }
}
