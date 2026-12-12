package top.kira.host;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class BackupImportTest {
    private static Path folder;

    private static byte[] zip(String name) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry(name));
            out.write(new byte[]{1, 2, 3});
        }
        return bytes.toByteArray();
    }

    private static Path copy(byte[] raw, long length, boolean cancel) throws Exception {
        BackupExportTask task = new BackupExportTask(() -> {});
        return BackupImport.copy(folder, new ByteArrayInputStream(raw), length, task, n -> {
            if (cancel) task.cancel();
        });
    }

    private static void refuse(byte[] bytes, long length, boolean cancel) throws Exception {
        int count = folder.toFile().list().length;
        try {
            copy(bytes, length, cancel);
            throw new AssertionError("Unexpected import");
        } catch (IOException expected) {
            if (folder.toFile().list().length != count) throw new AssertionError("Partial or duplicate file");
        }
    }

    private static void put(byte[] destination, int offset, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(bytes, 0, destination, offset, bytes.length);
    }

    public static void main(String[] args) throws Exception {
        folder = Files.createTempDirectory("import-test");
        byte[] panel = zip("config/settings.json");
        Path imported = copy(panel, -1, false);
        if (!imported.getFileName().toString().matches("import-[0-9a-f]{64}\\.zip")) throw new AssertionError();
        refuse(panel, panel.length, false);
        refuse(zip("../outside"), -1, false);
        refuse(zip("unknown.txt"), -1, false);
        refuse(panel, panel.length + 1, false);
        refuse(panel, Long.MAX_VALUE, false);
        refuse(zip("data.db"), -1, true);
        refuse(new byte[1536], -1, false);
        byte[] tar = new byte[1536];
        put(tar, 0, "opt/KiraAI/");
        put(tar, 148, "        ");
        put(tar, 257, "ustar ");
        int sum = 0;
        for (byte b : tar) sum += b & 255;
        put(tar, 148, String.format(Locale.ROOT, "%06o\0 ", sum));
        if (!copy(tar, tar.length, false).toString().endsWith(".tar")) throw new AssertionError();
        tar[0]++;
        refuse(tar, -1, false);
        if (!java.util.Arrays.equals(panel, Files.readAllBytes(imported))) throw new AssertionError();
        System.out.println("10 backup import checks passed");
    }
}
