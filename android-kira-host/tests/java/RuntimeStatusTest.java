package top.kira.host;

import org.json.JSONObject;

/** Exercises the persisted status used by the dashboard, drawer and notification. */
public final class RuntimeStatusTest {
    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }

    private static JSONObject interrupted(String phase, boolean installed) throws Exception {
        JSONObject status = new JSONObject().put("manager_ready", true).put("transfer_active", true);
        RuntimeStatus.component(status, "snowluma").put("state", phase).put("installed", installed)
            .put("running", true).put("version", "old").put("qq_version", "old").put("pid", 42)
            .put("detail", "旧进度").put("health", new JSONObject());
        return status;
    }

    private static void ended(String phase, boolean present) throws Exception {
        JSONObject status = interrupted(phase, !present);
        JSONObject bridge = RuntimeStatus.component(status, "snowluma");
        bridge.put("installing", phase.equals("starting")).put("install_failed", present);
        RuntimeStatus.markInactive(status, present);
        require(!status.getBoolean("manager_ready") && !status.getBoolean("transfer_active"), "dead transfer");
        require(!bridge.getBoolean("running") && !bridge.getBoolean("installing"), "dead process");
        require(bridge.getBoolean("installed") == present && !bridge.getBoolean("install_failed"), "stale install");
        require(!bridge.has("health") && bridge.getInt("pid") == 0, "stale owner");
        require(!bridge.getString("detail").equals("旧进度"), "stale detail");
        if (!present) require(!bridge.has("version") && !bridge.has("qq_version"), "stale versions");
        String expected = present ? "已停止" : "未安装";
        require(RuntimeStatus.snowlumaPhase(bridge).equals(expected), "wrong drawer state");
        require(RuntimeStatus.summary(status).endsWith(expected), "wrong notification state");
    }

    public static void main(String[] args) throws Exception {
        ended("starting", true);
        ended("updating", false);
        ended("uninstalling", false);
        JSONObject unsafe = interrupted("error", true);
        JSONObject bridge = RuntimeStatus.component(unsafe, "snowluma").put("unsafe_stop", true);
        RuntimeStatus.markInactive(unsafe, false);
        require(bridge.getInt("pid") == 42 && RuntimeStatus.hasUnsafeStop(unsafe), "lost unresolved owner");
        require(RuntimeStatus.snowlumaPhase(bridge).equals("停止待核验"), "hidden cleanup warning");
        bridge.put("unsafe_stop", false).put("install_failed", true);
        require(RuntimeStatus.snowlumaPhase(bridge).equals("安装失败"), "lost install failure");
        bridge.put("state", "uninstalling");
        require(RuntimeStatus.snowlumaPhase(bridge).equals("正在卸载"), "stale failure hid uninstall");
        require(!RuntimeStatus.canMaintainSnowLuma(unsafe), "maintenance during uninstall");
        bridge.put("state", "ready");
        require(RuntimeStatus.canMaintainSnowLuma(unsafe), "blocked normal repair");
        bridge.put("state", "updating");
        require(!RuntimeStatus.canMaintainSnowLuma(unsafe), "duplicate repair");
        bridge.put("state", "stopped").put("detail", "尚未安装本机 SnowLuma");
        RuntimeStatus.markInactive(unsafe, true);
        require(!bridge.has("detail"), "stale stopped detail after install");
        bridge.put("unsafe_stop", true);
        require(!RuntimeStatus.canMaintainSnowLuma(unsafe), "maintenance on unresolved owner");
        System.out.println("11 status checks passed");
    }
}
