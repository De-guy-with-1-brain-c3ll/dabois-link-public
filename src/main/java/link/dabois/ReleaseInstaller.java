package link.dabois;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/** Detached Java process. It must run after the launcher releases the old JAR. */
public final class ReleaseInstaller {
    private ReleaseInstaller() {}

    public static void main(String[] args) throws IOException {
        long pid = Long.parseLong(args[0]);
        Instant start = Instant.parse(args[1]);
        Path live = Path.of(args[2]);
        Path staged = Path.of(args[3]);
        try {
            ProcessHandle.of(pid).filter(process -> process.info().startInstant().filter(start::equals).isPresent())
                    .ifPresent(process -> process.onExit().join());
            if (!args[4].equals(sha256(live)) || !args[5].equals(sha256(staged))) {
                throw new IOException("The existing or staged JAR changed. The installed JAR was kept.");
            }
            Files.move(staged, live, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            System.out.println("DABOIS Link update installed.");
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    static String sha256(Path path) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var input = new java.security.DigestInputStream(Files.newInputStream(path), digest)) {
                input.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
