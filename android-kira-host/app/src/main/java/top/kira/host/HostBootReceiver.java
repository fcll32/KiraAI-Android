package top.kira.host;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.Set;

/**
 * 开机或应用更新后，按打开应用时同样的条件恢复运行：用户手动停止过、没选组件、
 * 只选了未安装的 SnowLuma 时都不启动。开机与 MY_PACKAGE_REPLACED 广播属于系统允许
 * 从后台启动前台服务的情形。
 */
public final class HostBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        if (RuntimeStatus.automaticStartPaused(context) || RuntimeStatus.alive(context)) return;
        Set<String> selected = ComponentSelection.load(context);
        boolean startable = selected.contains("kira")
            || (selected.contains("snowluma") && RuntimeStatus.snowlumaInstalled(context, RuntimeStatus.read(context)));
        if (!startable) return;
        Intent command = new Intent(context, HostService.class).setAction(HostService.CONTROL)
            .putExtra(HostService.COMPONENT, "all").putExtra(HostService.ACTION, "start")
            .putExtra(HostService.RESUME, true);
        try { context.startForegroundService(command); }
        catch (RuntimeException ignored) { /* 系统拒绝时等用户打开应用再恢复，与原行为一致。 */ }
    }
}
