package top.kira.host;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Cross-process records. Read the size and data from the same inode, even during a rename. */
final class RuntimeFiles {
    static final int JSON_LIMIT = 64 * 1024;

    private RuntimeFiles() {}

    static byte[] read(Path path, int limit) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid runtime record");
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long size = file.size();
            if (size < 0 || size > limit) throw new IOException("Runtime record exceeds size limit");
            ByteBuffer data = ByteBuffer.allocate((int) size);
            while (data.hasRemaining()) {
                if (file.read(data) <= 0) throw new IOException("Incomplete runtime record");
            }
            if (file.size() != size) throw new IOException("Runtime record changed during read");
            return data.array();
        }
    }

    static void publish(Path target, byte[] data, boolean durable) throws IOException {
        Path directory = target.getParent();
        if (data.length > JSON_LIMIT || directory == null || Files.isSymbolicLink(directory)
                || Files.isSymbolicLink(target)) throw new IOException("Invalid runtime record");
        Files.createDirectories(directory);
        Path part = Files.createTempFile(directory, ".record-", ".tmp");
        try {
            try (FileOutputStream output = new FileOutputStream(part.toFile())) {
                output.write(data);
                if (durable) output.getFD().sync();
            }
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }
}
