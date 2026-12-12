package top.kira.host;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Import only into the archive inventory. The host checks every member again before restoring. */
final class BackupImport {
    private static final long RESERVE = 32L << 20;
    private static final long ZIP_LIMIT = 4L << 30;
    interface Progress { void update(long bytes); }
    static final class Invalid extends IOException { }
    static final class Full extends IOException { }

    static Path copy(Path directory, InputStream input, long length, BackupExportTask task, Progress progress)
            throws Exception {
        Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid backup folder");
        File folder = directory.toFile();
        if (length > folder.getUsableSpace() - RESERVE) throw new Full();
        // Only the process-wide transfer slot can create these temporary files.
        try (java.nio.file.DirectoryStream<Path> stale = Files.newDirectoryStream(directory, ".import-*.part")) {
            for (Path file : stale) if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(file);
        }
        Path part = Files.createTempFile(directory, ".import-", ".part");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long count = 0, next = 0;
            byte[] buffer = new byte[128 * 1024];
            try (OutputStream out = Files.newOutputStream(part, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                while (true) {
                    task.checkpoint();
                    int read = input.read(buffer);
                    if (read < 0) break;
                    if (read == 0 || (length >= 0 && count + read > length)) throw new Invalid();
                    if (count >= next) {
                        if (folder.getUsableSpace() < RESERVE + (1 << 20)) throw new Full();
                        next = count + (1 << 20);
                    }
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    count += read;
                    progress.update(count);
                }
            }
            task.checkpoint();
            if (count == 0 || (length >= 0 && count != length)) throw new Invalid();
            String format = format(part.toFile(), task);
            StringBuilder sha = new StringBuilder();
            for (byte b : digest.digest()) sha.append(String.format(Locale.ROOT, "%02x", b & 255));
            Path target = directory.resolve("import-" + sha + format);
            // Do not replace an existing import or put a cancelled transfer in the inventory.
            task.checkpoint();
            Files.move(part, target);
            try { task.commit(); }
            catch (IOException cancelled) { Files.deleteIfExists(target); throw cancelled; }
            return target;
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static String format(File file, BackupExportTask task) throws IOException {
        try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
            if (input.length() < 4) throw new Invalid();
            if (input.readInt() == 0x504b0304) {
                checkZip(file, task);
                return ".zip";
            }
            if (input.length() < 1536 || input.length() % 512 != 0) throw new Invalid();
            byte[] header = new byte[512];
            input.seek(0);
            input.readFully(header);
            if (header[257] != 'u' || header[258] != 's' || header[259] != 't'
                    || header[260] != 'a' || header[261] != 'r') throw new Invalid();
            int sum = 0, expected = 0;
            for (int i = 0; i < header.length; i++) {
                if (i >= 148 && i < 156) {
                    sum += 32;
                    if (header[i] >= '0' && header[i] <= '7') expected = expected * 8 + header[i] - '0';
                } else sum += header[i] & 255;
            }
            String first = new String(header, 0, 100, java.nio.charset.StandardCharsets.US_ASCII);
            if (sum != expected || !first.startsWith("opt/KiraAI/")) throw new Invalid();
            byte[] tail = new byte[1024];
            input.seek(input.length() - tail.length);
            input.readFully(tail);
            if (!Arrays.equals(tail, new byte[1024])) throw new Invalid();
            return ".tar";
        }
    }

    private static void checkZip(File file, BackupExportTask task) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            boolean kira = false;
            long remaining = ZIP_LIMIT;
            Set<String> seen = new HashSet<>();
            if (zip.size() > 500_000) throw new Invalid();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                task.checkpoint();
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.getSize() < 0 || (remaining -= entry.getSize()) < 0 || !seen.add(name)
                        || name.isEmpty() || name.startsWith("/") || name.contains("\\") || name.contains(":")
                        || name.contains("//") || ("/" + name + "/").contains("/../")
                        || ("/" + name + "/").contains("/./")) throw new Invalid();
                if (!entry.isDirectory() && (name.equals("data.db") || name.startsWith("config/")
                        || name.startsWith("plugins/") || name.startsWith("plugin_data/")
                        || name.startsWith("webchat/") || name.equals("persona.txt"))) kira = true;
            }
            if (!kira) throw new Invalid();
        }
    }
}
