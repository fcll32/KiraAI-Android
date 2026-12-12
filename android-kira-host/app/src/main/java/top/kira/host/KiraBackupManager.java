package top.kira.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.os.CancellationSignal;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Menu-only backup inventory, explicit export/delete/restore, and the existing host backup action. */
final class KiraBackupManager {
    private static final int EXPORT = 46, IMPORT = 47;
    private final Activity activity;
    private final Runnable create, restore;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean destroyed, busy;
    private int generation;
    private int listingRevision;
    private Future<?> listing;
    private AlertDialog dialog, progress;
    private Entry pendingExport;
    private BackupExportTask exportTask;

    private static final class Entry {
        File file;
        long size, modified, created;
        boolean complete;
        String sha = "";
        boolean imported() { return file.getName().startsWith("import-"); }
        boolean panel() { return file.getName().endsWith(".zip"); }
    }

    KiraBackupManager(Activity activity, Runnable create, Runnable restore) {
        this.activity = activity; this.create = create; this.restore = restore;
    }
    private File folder() { return new File(RuntimeStatus.directory(activity), "backups"); }
    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    void show() {
        if (destroyed) return;
        if (busy) { message("正在处理备份，请稍候"); return; }
        if (dialog != null && dialog.isShowing()) return;
        LinearLayout content = ShellCards.column(activity, 20);
        TextView description = ShellCards.text(activity,
            "支持手机版 TAR 和官方面板 ZIP。导入后需手动恢复，请只使用可信备份。", 13, ShellTheme.MUTED);
        content.addView(description,new LinearLayout.LayoutParams(-1,-2));
        Button add = new Button(activity);
        add.setText("新建备份");
        ShellDialogs.tintButton(add, ShellTheme.ACCENT, true);
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(-1, dp(48));
        addParams.topMargin = dp(13); addParams.bottomMargin = dp(12);
        LinearLayout controls = new LinearLayout(activity);
        controls.addView(add, new LinearLayout.LayoutParams(0, -1, 1));
        Button pick = new Button(activity);
        pick.setText("导入备份");
        ShellDialogs.tintButton(pick, ShellTheme.ACCENT, false);
        LinearLayout.LayoutParams pickParams = new LinearLayout.LayoutParams(0, -1, 1);
        pickParams.leftMargin = dp(10);
        controls.addView(pick, pickParams);
        pick.setOnClickListener(view -> chooseBackup());
        content.addView(controls, addParams);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        content.addView(list, new LinearLayout.LayoutParams(-1, -2));
        dialog = ShellDialogs.builder(activity, ShellDialogs.Card.ARCHIVE).setTitle("KiraAI 备份管理")
            .setView(ShellDialogs.scroll(activity, content, .42f)).setPositiveButton("关闭", null)
            .setNeutralButton("刷新", null).create();
        int current = ++generation;
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            .setOnClickListener(view -> load(list, current)));
        dialog.setOnDismissListener(ignored -> {
            if (generation == current) {
                generation++;
                cancelListing();
                dialog = null;
            }
        });
        add.setOnClickListener(view -> { if (dialog != null) dialog.dismiss(); create.run(); });
        dialog.show();
        load(list, current);
    }

    private TextView text(String value, int size) {
        TextView text = new TextView(activity);
        text.setText(value); text.setTextSize(size); text.setTextColor(ShellTheme.INK);
        text.setPadding(0, dp(5), 0, dp(7));
        return text;
    }

    private void load(LinearLayout list, int current) {
        cancelListing();
        int revision = listingRevision;
        list.removeAllViews(); list.addView(text("正在读取并校验备份…", 13));
        listing = worker.submit(() -> {
            try {
                List<Entry> entries = entries();
                ui(() -> {
                    if (generation != current || listingRevision != revision || dialog == null) return;
                    list.removeAllViews();
                    long complete = entries.stream().filter(item -> item.complete && !item.imported()).count();
                    inventory(list, complete, entries.size());
                    if (entries.isEmpty()) {
                        TextView empty = text("还没有备份\n可新建备份，或从文件导入。", 14);
                        empty.setGravity(Gravity.CENTER);
                        empty.setPadding(dp(16), dp(18), dp(16), dp(18));
                        list.addView(empty, new LinearLayout.LayoutParams(-1, -2));
                    }
                    for (Entry entry : entries) addEntry(list, entry, current);
                });
            } catch (Exception failure) {
                ui(() -> {
                    if (generation == current && listingRevision == revision) {
                        list.removeAllViews();
                        list.addView(text("备份目录暂时无法读取，请稍后刷新。", 13));
                    }
                });
            }
        });
    }

    private void cancelListing() {
        listingRevision++;
        if (listing != null) listing.cancel(true);
        listing = null;
    }

    private void inventory(LinearLayout list, long complete, int total) {
        LinearLayout summary = new LinearLayout(activity);
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setPadding(dp(16), dp(12), dp(16), dp(12));
        summary.setBackground(folderSurface(24, ShellTheme.SURFACE, ShellTheme.SURFACE));
        TextView count = text(complete + " / 2", 25);
        count.setTextColor(ShellTheme.ACCENT);
        count.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        summary.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        TextView caption = text("本机完整备份\n共 " + total + " 份档案", 12);
        caption.setGravity(Gravity.END);
        caption.setTextColor(ShellTheme.MUTED);
        summary.addView(caption);
        list.addView(summary, new LinearLayout.LayoutParams(-1, -2));
        TextView policy = text("本机新建的完整备份保留最近 2 份。导入文件单独保留，可手动删除。", 11);
        policy.setTextColor(ShellTheme.MUTED);
        policy.setPadding(dp(2), dp(10), dp(2), dp(10));
        list.addView(policy);
    }

    private GradientDrawable folderSurface(int radius, int top, int bottom) {
        GradientDrawable ticket=ShellTheme.gradient(activity,0xFF000000 | (top & 0x00FFFFFF),
            0xFF000000 | (bottom & 0x00FFFFFF),radius,ShellTheme.LINE);
        return ticket;
    }

    private void addEntry(LinearLayout parent, Entry entry, int current) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(12));
        row.setBackground(folderSurface(20, ShellTheme.SURFACE, ShellTheme.PEARL_END));
        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView kind = text(entry.panel() ? "面板数据 · ZIP" : entry.imported() ? "导入的完整备份 · TAR" : "KiraAI 备份", 11);
        kind.setTypeface(Typeface.MONOSPACE);
        kind.setTextColor(ShellTheme.MUTED);
        top.addView(kind, new LinearLayout.LayoutParams(0, -2, 1));
        TextView size = text(RuntimeStatus.bytes(entry.size), 12);
        size.setTextColor(ShellTheme.ACCENT);
        top.addView(size);
        row.addView(top, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout facts = new LinearLayout(activity);
        facts.setOrientation(LinearLayout.VERTICAL);
        TextView date = text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(entry.created)), 17);
        date.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        facts.addView(date);
        TextView name = text(entry.imported() ? "SHA-256  " + entry.file.getName().substring(7, 23) + "…" : entry.file.getName(), 11); name.setTextColor(ShellTheme.MUTED); facts.addView(name);
        row.addView(facts);
        ShellCards.badge(row, entry.complete ? (entry.imported() ? "已导入 · 恢复时校验内容" : "已校验 · 可导出") : "待核验 · 请保留原文件", entry.complete ? ShellTheme.SKY_INK : ShellTheme.ACCENT);
        View divider = new View(activity);
        divider.setBackgroundColor(ShellTheme.LINE);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, dp(1));
        dividerParams.bottomMargin = dp(8);
        row.addView(divider, dividerParams);
        LinearLayout actions = new LinearLayout(activity);
        Button recover = new Button(activity); recover.setText("恢复"); ShellDialogs.tintButton(recover, ShellTheme.ACCENT, false);
        Button export = new Button(activity); export.setText("导出档案"); ShellDialogs.tintButton(export, ShellTheme.ACCENT, false);
        Button delete = new Button(activity); delete.setText("删除"); ShellDialogs.tintButton(delete, ShellTheme.ACCENT, false);
        // 只有校验通过的备份可以恢复；待核验的档案仍可导出或删除。
        recover.setEnabled(entry.complete);
        actions.addView(recover, new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams exportParams = new LinearLayout.LayoutParams(0, dp(48), 1.3f); exportParams.leftMargin = dp(8);
        actions.addView(export, exportParams);
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(0, dp(48), 1); deleteParams.leftMargin = dp(8);
        actions.addView(delete, deleteParams); row.addView(actions);
        recover.setOnClickListener(view -> ShellDialogs.builder(activity, ShellDialogs.Card.ARCHIVE).setTitle("恢复这份备份？")
            .setMessage((entry.panel() ? "将合并面板数据，覆盖同名配置、插件和聊天文件，保留当前核心。"
                    : "当前的程序、配置、插件和聊天会被这份备份替换。")
                + (entry.imported() ? "\n备份可能包含可执行程序或插件，请确认来源可信。" : "")
                + "\n恢复期间 KiraAI 会暂时停止，完成后回到此前的运行状态。"
                + "\n被替换的当前内容会在应用内保留一份；上一次恢复留下的那份会被清除。")
            .setNegativeButton("取消", null).setPositiveButton("恢复", (confirm, which) -> requestRestore(entry)).show());
        export.setOnClickListener(view -> export(entry));
        delete.setOnClickListener(view -> ShellDialogs.builder(activity, ShellDialogs.Card.ARCHIVE).setTitle("删除这份备份？")
            .setMessage(entry.file.getName() + "\n该备份将从应用私有目录删除。")
            .setNegativeButton("取消", null).setPositiveButton("删除", (confirm, which) -> {
                worker.execute(() -> {
                    try {
                        check(entry);
                        File metadata = new File(folder(), entry.file.getName() + ".json");
                        if (metadata.exists() && (!metadata.isFile() || Files.isSymbolicLink(metadata.toPath())))
                            throw new IOException("备份记录已变化，请刷新后重试");
                        Files.delete(entry.file.toPath());
                        Files.deleteIfExists(metadata.toPath());
                        ui(() -> { message("备份已删除"); if (generation == current) load(parent, current); });
                    } catch (Exception failure) { ui(() -> message("删除失败，请刷新后重试")); }
                });
            }).show());
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.topMargin = dp(10);
        parent.addView(row, rowParams);
    }

    /** Hands the confirmed archive to the host runtime: one private request file authorises one restore. */
    private void requestRestore(Entry entry) {
        if (busy) { message("正在处理备份，请稍候"); return; }
        worker.execute(() -> {
            try {
                check(entry);
                if (!entry.complete || !entry.sha.matches("[0-9a-f]{64}")) throw new IOException("Backup is not verified");
                File directory = RuntimeStatus.directory(activity);
                File request = new File(directory, "restore-request.json");
                String body = new JSONObject().put("schema", "kira-restore-request/v1")
                    .put("filename", entry.file.getName()).put("sha256", entry.sha).toString();
                RuntimeFiles.publish(request.toPath(), body.getBytes(StandardCharsets.UTF_8), true);
                ui(() -> { if (dialog != null) dialog.dismiss(); restore.run(); });
            } catch (Exception failure) { ui(() -> message("无法提交恢复，请刷新后重试")); }
        });
    }

    private List<Entry> entries() throws Exception {
        List<Entry> entries = new ArrayList<>();
        File directory = folder();
        if (!directory.exists()) return entries;
        if (Files.isSymbolicLink(directory.toPath()) || !directory.isDirectory()) throw new IOException("Invalid backup directory");
        File[] files = directory.listFiles();
        if (files == null) throw new IOException("Cannot list backups");
        for (File file : files) {
            if (destroyed || Thread.currentThread().isInterrupted()) throw new IOException("Closed");
            boolean imported = file.getName().matches("import-[0-9a-f]{64}\\.(tar|zip)");
            if ((!imported && !file.getName().matches("kira-[0-9]{8}-[0-9]{6}-[0-9a-f]{8}\\.tar"))
                || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            Entry entry = new Entry(); entry.file = file; entry.size = file.length(); entry.modified = file.lastModified(); entry.created = entry.modified;
            File metadata = new File(directory, file.getName() + ".json");
            if (imported) {
                entry.sha = file.getName().substring(7, 71);
                entry.complete = entry.sha.equals(hash(entry));
            } else if (!Files.isSymbolicLink(metadata.toPath()) && metadata.isFile() && metadata.length() <= 8192) {
                try {
                    JSONObject record = new JSONObject(new String(Files.readAllBytes(metadata.toPath()), StandardCharsets.UTF_8));
                    String expected = record.optString("sha256");
                    if ("kira-backup/v1".equals(record.optString("schema")) && "complete".equals(record.optString("state"))
                        && file.getName().equals(record.optString("filename")) && entry.size == record.optLong("size", -1)
                        && entry.modified == record.optLong("archive_mtime_ns", -1) / 1000000L && expected.matches("[0-9a-f]{64}")) {
                        entry.complete = expected.equals(hash(entry));
                        if (entry.complete) { entry.sha = expected; entry.created = record.optLong("created_at_unix_ms", entry.modified); }
                    }
                } catch (Exception invalid) {
                    if (destroyed || Thread.currentThread().isInterrupted()) throw invalid;
                    entry.complete = false;
                }
            }
            entries.add(entry);
        }
        entries.sort(Comparator.comparingLong((Entry entry) -> entry.created).reversed());
        return entries;
    }

    private void check(Entry entry) throws IOException {
        File directory = folder();
        if (Files.isSymbolicLink(directory.toPath()) || !directory.isDirectory()
            || !entry.file.getCanonicalFile().getParentFile().equals(directory.getCanonicalFile())
            || !Files.isRegularFile(entry.file.toPath(), LinkOption.NOFOLLOW_LINKS)
            || entry.file.length() != entry.size || entry.file.lastModified() != entry.modified)
            throw new IOException("备份已变化，请刷新后重试");
    }

    private String hash(Entry entry) throws Exception {
        check(entry);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(entry.file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[128 * 1024]; int read;
            while ((read = input.read(buffer)) != -1) {
                if (destroyed || Thread.currentThread().isInterrupted()) throw new IOException("Closed");
                digest.update(buffer, 0, read);
            }
        }
        check(entry);
        return hex(digest.digest());
    }

    private void export(Entry entry) {
        if (busy || pendingExport != null) { message("请先完成当前导出"); return; }
        if (!BackupExportTask.available()) { message("上次导出仍在释放保存位置，请稍后重试"); return; }
        pendingExport = entry;
        try {
            activity.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(entry.panel() ? "application/zip" : "application/x-tar").putExtra(Intent.EXTRA_TITLE, entry.file.getName()), EXPORT);
        } catch (RuntimeException failure) { pendingExport = null; message("无法打开保存位置选择器"); }
    }

    private void chooseBackup() {
        if (busy || pendingExport != null || !BackupExportTask.available()) {
            message("请等待上一项操作完成"); return;
        }
        try {
            activity.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), IMPORT);
        } catch (RuntimeException failure) { message("无法打开系统文件选择器"); }
    }

    private void importFile(Uri uri) {
        if (busy || !"content".equals(uri.getScheme())) { message("请重新选择备份文件"); return; }
        if (dialog != null) dialog.dismiss();
        CancellationSignal signal = new CancellationSignal();
        BackupExportTask task = new BackupExportTask(signal::cancel);
        exportTask = task;
        busy = true;
        TextView label = text("正在读取文件…", 14);
        LinearLayout body = ShellCards.column(activity, 20);
        body.addView(label);
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        body.addView(bar);
        Runnable cancel = () -> {
            if (exportTask == task && task.cancel()) { finishExport(); message("已取消导入"); show(); }
        };
        progress = ShellDialogs.builder(activity, ShellDialogs.Card.ARCHIVE).setTitle("导入 KiraAI 备份")
            .setView(body).setNegativeButton("取消", (d, which) -> cancel.run()).create();
        progress.setOnCancelListener(d -> cancel.run());
        progress.show();
        String[] error = {"无法读取备份，请检查文件和可用空间"};
        boolean started = task.start(() -> {
            try (AssetFileDescriptor descriptor = activity.getContentResolver().openAssetFileDescriptor(uri, "r", signal)) {
                if (descriptor == null) return;
                task.checkpoint();
                try (InputStream input = descriptor.createInputStream()) {
                    task.attach(input);
                    long[] next = {0};
                    BackupImport.copy(folder().toPath(), input, descriptor.getLength(), task, count -> {
                        long now = SystemClock.elapsedRealtime();
                        if (now < next[0]) return;
                        next[0] = now + 160;
                        ui(() -> { if (exportTask == task) label.setText("已读取 " + RuntimeStatus.bytes(count)); });
                    });
                }
            } catch (java.nio.file.FileAlreadyExistsException duplicate) { error[0] = "这份备份已导入"; }
            catch (BackupImport.Full full) { error[0] = "存储空间不足，无法导入"; }
            catch (BackupImport.Invalid | java.util.zip.ZipException bad) { error[0] = "请选择完整的手机版 TAR 或官方面板 ZIP（解压后最多 4 GiB）"; }
            catch (Exception ignored) { /* Keep the generic provider error. */ }
        }, () -> ui(() -> {
            if (exportTask != task) return;
            finishExport();
            message(task.committed() ? "已导入，点击恢复后才会应用" : error[0]);
            show();
        }));
        if (!started) { finishExport(); message("请等待上一项操作完成"); show(); }
    }

    boolean result(int request, int result, Intent data) {
        if (request == IMPORT) {
            if (!destroyed && result == Activity.RESULT_OK && data != null && data.getData() != null)
                importFile(data.getData());
            return true;
        }
        if (request != EXPORT) return false;
        Entry entry = pendingExport; pendingExport = null;
        if (destroyed || entry == null || result != Activity.RESULT_OK || data == null || data.getData() == null) return true;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) { message("请选择系统文件保存位置"); return true; }
        CancellationSignal signal = new CancellationSignal();
        BackupExportTask task = new BackupExportTask(signal::cancel);
        exportTask = task;
        busy = true;
        LinearLayout content = new LinearLayout(activity); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(20), dp(12), dp(20), dp(12));
        TextView label = text("正在导出备份…", 13); content.addView(label);
        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal); bar.setMax(100); ShellDialogs.styleProgress(bar); content.addView(bar);
        progress = ShellDialogs.builder(activity, ShellDialogs.Card.ARCHIVE).setTitle("导出 KiraAI 备份").setView(content)
            .setNegativeButton("取消", (dialog, which) -> cancelExport(task)).create();
        progress.setOnCancelListener(dialog -> cancelExport(task)); progress.show();
        boolean started = task.start(() -> {
            try {
                task.checkpoint();
                check(entry);
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (InputStream input = Files.newInputStream(entry.file.toPath(), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
                     AssetFileDescriptor descriptor = activity.getContentResolver().openAssetFileDescriptor(uri, "wt", signal)) {
                    if (descriptor == null) throw new IOException("Cannot open document");
                    task.checkpoint();
                    try (OutputStream output = descriptor.createOutputStream()) {
                        task.attach(output);
                        long done = 0, last = 0; byte[] bytes = new byte[128 * 1024]; int read;
                        while (true) {
                            task.checkpoint();
                            read = input.read(bytes);
                            task.checkpoint();
                            if (read == -1) break;
                            output.write(bytes, 0, read);
                            task.checkpoint();
                            digest.update(bytes, 0, read); done += read;
                            if (SystemClock.elapsedRealtime() - last > 150) {
                                final long count = done; last = SystemClock.elapsedRealtime();
                                ui(() -> {
                                    if (exportTask != task) return;
                                    bar.setProgress((int) (count * 100 / Math.max(1, entry.size)));
                                    label.setText(RuntimeStatus.bytes(count) + " / " + RuntimeStatus.bytes(entry.size));
                                });
                            }
                        }
                        check(entry);
                        if (done != entry.size || (entry.complete && !entry.sha.equals(hex(digest.digest())))) throw new IOException("Backup changed during export");
                        output.flush();
                        task.checkpoint();
                    }
                }
                task.commit();
            } catch (Exception failure) {
                try { android.provider.DocumentsContract.deleteDocument(activity.getContentResolver(), uri); } catch (Exception ignored) { }
            }
        }, () -> ui(() -> {
            if (exportTask != task) return;
            finishExport();
            message(task.committed() ? "备份已导出" : "备份未完成导出，目标位置可能有残留文件");
        }));
        if (!started) {
            finishExport();
            message("上次导出仍在释放保存位置，请稍后重试；刚选的位置可能留下空文件。");
        }
        return true;
    }

    private void cancelExport(BackupExportTask task) {
        if (exportTask != task || !task.cancel()) return;
        finishExport();
        if (!destroyed) message("已请求取消导出，保存位置释放后可重试；目标位置可能有未完成文件。");
    }

    private void finishExport() {
        exportTask = null;
        busy = false;
        if (progress != null) { progress.dismiss(); progress = null; }
    }

    void destroy() {
        destroyed = true;
        BackupExportTask task = exportTask;
        if (task != null) task.cancel();
        finishExport();
        generation++;
        cancelListing();
        if (dialog != null) dialog.dismiss();
        if (progress != null) progress.dismiss();
        worker.shutdownNow();
    }
    private void ui(Runnable action) { activity.runOnUiThread(() -> { if (!destroyed && !activity.isFinishing()) action.run(); }); }
    private void message(String value) { Toast.makeText(activity, value, Toast.LENGTH_SHORT).show(); }
    private static String hex(byte[] data) { StringBuilder value = new StringBuilder(); for (byte part : data) value.append(String.format(Locale.ROOT, "%02x", part & 255)); return value.toString(); }
}
