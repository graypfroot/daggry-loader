package daggry.loader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Disk {
    private static final int TRIES = 10, PAUSE = 50;

    interface Step<T> {
        T run() throws IOException;
    }

    static <T> T patiently(Step<T> step) throws IOException {
        for (int left = TRIES;; left--) {
            try {
                return step.run();
            } catch (NoSuchFileException none) {
                throw none;
            } catch (FileSystemException busy) {
                if (left == 0) throw busy;
                try {
                    Thread.sleep(PAUSE);
                } catch (InterruptedException stop) {
                    throw busy;
                }
            }
        }
    }

    static Path next(Path file) {
        return file.resolveSibling(file.getFileName() + ".new");
    }

    static String read(Path file) throws IOException {
        return new String(patiently(() -> Files.readAllBytes(file)), StandardCharsets.UTF_8);
    }

    static void write(Path file, byte[] bytes) throws IOException {
        patiently(() -> {
            put(file, bytes);
            return file;
        });
    }

    private static void put(Path file, byte[] bytes) throws IOException {
        try (FileChannel to = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            for (ByteBuffer left = ByteBuffer.wrap(bytes); left.hasRemaining();) to.write(left);
            to.force(true);
        }
    }

    static void move(Path from, Path to) throws IOException {
        patiently(() -> Files.move(from, to, StandardCopyOption.ATOMIC_MOVE));
    }

    static void save(Path file, byte[] bytes) throws IOException {
        IOException error = save(Map.of(file, bytes)).get(file);
        if (error != null) throw error;
    }

    static Map<Path, IOException> save(Map<Path, byte[]> files) {
        Map<Path, IOException> failed = new HashMap<>();
        Set<Path> written = new HashSet<>();
        List<Path> busy = List.copyOf(files.keySet());
        for (int left = TRIES;; left--) {
            for (Path file : busy) {
                try {
                    if (!written.contains(file)) {
                        put(next(file), files.get(file));
                        written.add(file);
                    }
                    Files.move(next(file), file, StandardCopyOption.ATOMIC_MOVE);
                    failed.remove(file);
                } catch (IOException error) {
                    failed.put(file, error);
                }
            }
            busy = failed.keySet().stream().filter(file -> failed.get(file) instanceof FileSystemException).toList();
            if (busy.isEmpty() || left == 0) return failed;
            try {
                Thread.sleep(PAUSE);
            } catch (InterruptedException stop) {
                return failed;
            }
        }
    }
}
