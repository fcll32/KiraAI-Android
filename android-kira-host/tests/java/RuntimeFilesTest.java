package top.kira.host;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

public final class RuntimeFilesTest {
    private static void reject(RunnableIO task) throws Exception {
        try { task.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Unsafe record accepted");
    }
    private interface RunnableIO { void run() throws IOException; }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("kira-records-");
        Path path = directory.resolve("status.json");
        Path alias = directory.resolve("alias");
        try {
            byte[] original = new byte[RuntimeFiles.JSON_LIMIT];
            RuntimeFiles.publish(path, original, true);
            if (!Arrays.equals(original, RuntimeFiles.read(path, original.length))) throw new AssertionError("boundary");
            reject(() -> RuntimeFiles.read(path, original.length - 1));
            reject(() -> RuntimeFiles.publish(path, new byte[original.length + 1], false));
            Files.createSymbolicLink(alias, path);
            reject(() -> RuntimeFiles.read(alias, original.length));
            reject(() -> RuntimeFiles.publish(alias, new byte[]{1}, false));
            if (!Arrays.equals(original, Files.readAllBytes(path))) throw new AssertionError("prior record lost");
            CompletableFuture<?>[] jobs = new CompletableFuture[4];
            for (int i = 0; i < jobs.length; ++i) {
                byte[] payload = new byte[512 * (i + 1)];
                Arrays.fill(payload, (byte) (i + 1));
                jobs[i] = CompletableFuture.runAsync(() -> {
                    try {
                        for (int j = 0; j < 24; ++j) {
                            RuntimeFiles.publish(path, payload, false);
                            byte[] result = RuntimeFiles.read(path, original.length);
                            if (result.length != 512 * result[0]) throw new AssertionError("partial record");
                            for (byte b : result) if (b != result[0]) throw new AssertionError("mixed records");
                        }
                    } catch (IOException failure) { throw new AssertionError(failure); }
                });
            }
            CompletableFuture.allOf(jobs).join();
        } finally {
            Files.deleteIfExists(alias);
            Files.deleteIfExists(path);
            Files.delete(directory);
        }
        System.out.println("RuntimeFiles OK");
    }
}
