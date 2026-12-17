import io.github.gringoestrangeiro.openradplugin.crypto.Identity;
import io.github.gringoestrangeiro.openradplugin.network.NetworkManagement;
import io.github.gringoestrangeiro.openradplugin.protocol.TlvCodec;
import io.github.gringoestrangeiro.openradplugin.session.Attachment;
import io.github.gringoestrangeiro.openradplugin.session.Provisioner;
import io.github.gringoestrangeiro.openradplugin.session.ServiceConfig;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;

public final class CreateNetwork {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("usage: CreateNetwork PROFILE_DIR NAME PASSWORD");
        Path directory = Path.of(args[0]).toAbsolutePath().normalize();
        String name = args[1];
        char[] password = args[2].toCharArray();
        Files.createDirectories(directory);
        Identity identity = Provisioner.loadOrRegister(directory, "DABOIS-network-creator",
                ServiceConfig.BOOTSTRAP, ServiceConfig.PORT, System.out::println);
        try (Attachment attachment = Attachment.connect(identity, ServiceConfig.PORT, identity.nodeName(), s -> { });
             NetworkManagement operation = NetworkManagement.createPrivate(name, password.clone(), 7, 9)) {
            var session = attachment.session();
            var membership = attachment.membership();
            session.send(operation.start());
            long until = System.nanoTime() + Duration.ofSeconds(25).toNanos();
            while (!operation.complete() && System.nanoTime() < until) {
                if (!session.ready(Duration.ofMillis(200))) continue;
                byte[] data = session.receive();
                switch (TlvCodec.operation(data)) {
                    case 38 -> membership.snapshot(data);
                    case 41, 42 -> membership.changes(data);
                    default -> { }
                }
                var result = operation.handle(data, membership);
                if (result != null) {
                    System.out.println("success=" + result.success() + " code=" + result.errorCode()
                            + " id=" + result.networkId());
                    if (!result.success()) System.exit(1);
                    return;
                }
            }
            throw new IOException("timed out creating network");
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }
}
