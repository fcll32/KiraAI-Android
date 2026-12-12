package top.kira.host;

import android.content.Context;
import android.os.FileObserver;
import android.os.Handler;
import android.os.SystemClock;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Single-flight status reader. Only the main handler schedules reads and accepts results. */
final class RuntimeMonitor {
    private final Context app;
    private final Handler main;
    private final Consumer<RuntimeStatus.Snapshot> listener;
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private final Runnable poll = this::poll;
    private FileObserver observer;
    private boolean active, reading, pending;
    private int generation;

    // Worker-only cache. Explicit actions always use fresh state, including installation checks.
    private int idleGeneration;
    private long nextIdleCheck;
    private boolean installed;

    RuntimeMonitor(Context context, Handler main, Consumer<RuntimeStatus.Snapshot> listener) {
        this.app = context.getApplicationContext();
        this.main = main;
        this.listener = listener;
    }

    @SuppressWarnings("deprecation") // The File constructor is unavailable on Android 9.
    static FileObserver watch(Context context, Runnable changed) {
        File directory = RuntimeStatus.directory(context);
        if (!directory.isDirectory() && !directory.mkdirs()) return null;
        FileObserver observer = new FileObserver(directory.getAbsolutePath(), FileObserver.CLOSE_WRITE
                | FileObserver.MOVED_TO | FileObserver.DELETE) {
            @Override public void onEvent(int event, String name) {
                if ("status.json".equals(name)) changed.run();
            }
        };
        observer.startWatching();
        return observer;
    }

    void start() {
        if (active) return;
        active = true;
        observer = watch(app, () -> main.post(this::changed));
        schedule(0);
    }

    void stop() {
        active = false;
        generation++;
        pending = false;
        main.removeCallbacks(poll);
        if (observer != null) observer.stopWatching();
        observer = null;
    }

    void close() {
        stop();
        reader.shutdownNow();
    }

    RuntimeStatus.Snapshot current() {
        // A queued background result must never undo a newer user action or panel validation.
        generation++;
        return RuntimeStatus.snapshot(app);
    }

    private void changed() {
        if (!active || pending) return;
        pending = true;
        if (!reading) schedule(120);
    }

    private void schedule(long delay) {
        main.removeCallbacks(poll);
        main.postDelayed(poll, delay);
    }

    private void poll() {
        if (!active || reading) return;
        pending = false;
        reading = true;
        int expected = generation;
        reader.execute(() -> {
            RuntimeStatus.Snapshot snapshot;
            try {
                snapshot = RuntimeStatus.snapshot(app, () -> checkInstallation(expected));
                if (snapshot.live) nextIdleCheck = 0;
            } catch (RuntimeException unavailable) {
                main.post(() -> deliver(expected, null));
                return;
            }
            main.post(() -> deliver(expected, snapshot));
        });
    }

    private boolean checkInstallation(int expected) {
        long now = SystemClock.elapsedRealtime();
        if (expected != idleGeneration || now >= nextIdleCheck) {
            installed = RuntimePaths.snowLumaInstalled(app);
            nextIdleCheck = now + 5000;
            idleGeneration = expected;
        }
        return installed;
    }

    private void deliver(int expected, RuntimeStatus.Snapshot snapshot) {
        reading = false;
        if (!active) return;
        if (expected != generation || snapshot == null) {
            schedule(snapshot == null ? 500 : 0);
            return;
        }
        listener.accept(snapshot);
        // File notifications carry progress. A bounded fallback also catches process death and expired health.
        if (active) schedule(pending ? 120 : !snapshot.live ? 4000 : RuntimeStatus.preparing(snapshot.status) ? 500 : 1500);
    }
}
