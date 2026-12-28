package cn.rq.warmpalm;

import java.util.Locale;

/** Main-thread state for a bounded display session. All times use elapsed realtime. */
final class DisplaySession {
    static final int MAX_LIMIT_C = 50;
    private static final int MAX_RISE_TENTHS = 20;
    private static final int MAX_MINUTES = 30;
    private static final long MINUTE_MS = 60_000L;

    private boolean active;
    private long started, lastCheck, duration;
    private int limit, first, peak, last;
    private boolean hasReadings;

    private static boolean readable(Integer tenths) {
        return tenths != null && tenths >= -500 && tenths <= 1200;
    }

    static String blocked(int limitC, Integer tenths, Integer thermal,
                          boolean unplugged, boolean healthy, int percent) {
        if (limitC < 30 || limitC > MAX_LIMIT_C) {
            return "请选择 30 至 " + MAX_LIMIT_C + "°C 的停止温度";
        }
        if (!unplugged) return "请先断开充电连接";
        if (!healthy) return "电池健康状态异常或未知";
        if (percent < 0 || percent > 100) return "无法获取电量";
        if (percent < 20) return "电量低于 20%";
        if (!readable(tenths)) return "无法获取有效电池温度";
        if (tenths < 100) return "电池温度低于 10°C";
        if (tenths >= limitC * 10) return "电池已达到停止温度";
        if (thermal == null || thermal < 0 || thermal > 6) return "无法获取系统热状态";
        if (thermal != 0) return "系统已报告热压力";
        return null;
    }

    String begin(long nowMs, int limitC, int minutes, Integer tenths, Integer thermal,
                 boolean unplugged, boolean healthy, int percent) {
        if (active) {
            String stopped = update(nowMs, tenths, thermal, unplugged, healthy, percent);
            return stopped != null ? stopped : "正在运行，请先结束本次体验";
        }
        if (nowMs < 0) return "系统计时异常";
        if (minutes < 1 || minutes > MAX_MINUTES) return "请选择 1 至 " + MAX_MINUTES + " 分钟";
        String reason = blocked(limitC, tenths, thermal, unplugged, healthy, percent);
        if (reason != null) return reason;
        started = lastCheck = nowMs;
        duration = minutes * MINUTE_MS;
        limit = limitC;
        first = peak = last = tenths;
        hasReadings = true;
        active = true;
        return null;
    }

    String update(long nowMs, Integer tenths, Integer thermal,
                  boolean unplugged, boolean healthy, int percent) {
        if (!active) return null;
        if (nowMs < lastCheck) return end("系统计时异常");
        lastCheck = nowMs;
        if (readable(tenths)) {
            last = tenths;
            peak = Math.max(peak, last);
        }
        String reason = blocked(limit, tenths, thermal, unplugged, healthy, percent);
        if (reason != null) return end(reason);
        if (last - first >= MAX_RISE_TENTHS) return end("电池温度已上升 2°C");
        if (remainingMs(nowMs) == 0) return end("计时结束");
        return null;
    }

    String end(String reason) {
        if (!active) return null;
        active = false;
        return reason == null || reason.trim().isEmpty() ? "已停止" : reason;
    }

    boolean running() {
        return active;
    }

    long remainingMs(long nowMs) {
        if (!active || nowMs < lastCheck) return 0;
        return Math.max(0L, duration - (nowMs - started));
    }

    String summary() {
        if (!hasReadings) return "";
        return String.format(Locale.ROOT, "起始 %.1f°C · 最高 %.1f°C · 最后 %.1f°C",
                first / 10.0, peak / 10.0, last / 10.0);
    }
}
