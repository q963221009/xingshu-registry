package com.dwl.registry.client.core;

/**
 * 星枢 v1.0.6 全链路泳道上下文透传器（Header {@code X-Xingshu-Lane}）：
 * <p>配合 {@link DwlTrafficRouter#chooseFromContext(String)} 使用，在 Servlet/Feign/虚拟线程请求链路中自动携带当前染色泳道。</p>
 */
public final class DwlLaneContextHolder {

    public static final String HEADER_LANE = "X-Xingshu-Lane";
    private static final ThreadLocal<String> CURRENT_LANE = new ThreadLocal<>();

    private DwlLaneContextHolder() {}

    public static void setLane(String lane) {
        if (lane == null || lane.isBlank()) {
            CURRENT_LANE.remove();
        } else {
            CURRENT_LANE.set(lane.trim());
        }
    }

    public static String getLane() {
        String v = CURRENT_LANE.get();
        return v == null ? "" : v;
    }

    public static void clear() {
        CURRENT_LANE.remove();
    }
}
