package link.dabois;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Properties;

record WorldInvite(String host, int port, String world, String fingerprint, int voicePort) {
    private static final String PREFIX = "DABOIS1.";

    WorldInvite {
        host = host.strip();
        if (!host.matches("[A-Za-z0-9.:-]{1,253}") || port < 1 || port > 65535
                || world.isBlank() || world.length() > 64 || !fingerprint.matches("[a-f0-9]{64}")
                || voicePort < 0 || voicePort > 65535) {
            throw new IllegalArgumentException("The world invite contains an invalid address, port, or server identity.");
        }
    }

    WorldInvite(String host, int port, String world, String fingerprint) {
        this(host, port, world, fingerprint, 0);
    }

    Guest.Invite connection() {
        return new Guest.Invite(host, port, world, fingerprint, voicePort);
    }

    String encode() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeUTF(host);
            output.writeShort(port);
            output.writeUTF(world);
            output.writeUTF(fingerprint);
            if (voicePort > 0) output.writeShort(voicePort);
        }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
    }

    static WorldInvite decode(String text) throws IOException {
        String value = text.strip();
        if (!value.startsWith(PREFIX) || value.length() > 1024) throw new IOException("Paste the full DABOIS world invite.");
        try (var input = new DataInputStream(new ByteArrayInputStream(Base64.getUrlDecoder().decode(value.substring(PREFIX.length()))))) {
            String host = input.readUTF();
            int port = input.readUnsignedShort();
            String name = input.readUTF();
            String pin = input.readUTF();
            int voicePort = input.available() == 0 ? 0 : input.readUnsignedShort();
            var invite = new WorldInvite(host, port, name, pin, voicePort);
            if (input.read() != -1) throw new IOException("The world invite has unexpected data.");
            return invite;
        } catch (IllegalArgumentException e) {
            throw new IOException("The world invite is invalid.", e);
        }
    }

    void remember(Path game) throws IOException {
        Path invites = game.resolve(HostSetup.DIRECTORY).resolve("world-invites");
        Link.secureDirectory(invites);
        var entry = new Properties();
        entry.setProperty("invite", encode());
        Link.save(invites.resolve(fingerprint + ".properties"), entry);
    }

    static List<WorldInvite> saved(Path game) throws IOException {
        Path invites = game.resolve(HostSetup.DIRECTORY).resolve("world-invites");
        if (Files.notExists(invites)) return List.of();
        var results = new ArrayList<WorldInvite>();
        try (var files = Files.list(invites)) {
            for (Path file : files.filter(path -> path.getFileName().toString().matches("[a-f0-9]{64}\\.properties")).sorted().toList()) {
                try {
                    WorldInvite invite = decode(Link.read(file).getProperty("invite", ""));
                    if (file.getFileName().toString().equals(invite.fingerprint + ".properties")) results.add(invite);
                } catch (IOException | IllegalArgumentException ignored) {
                    // A damaged invite does not hide the rest of the list.
                }
            }
        }
        return results;
    }
}
