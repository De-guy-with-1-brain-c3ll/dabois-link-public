import io.github.gringoestrangeiro.openradplugin.crypto.Identity;
import io.github.gringoestrangeiro.openradplugin.network.NetworkJoin;
import io.github.gringoestrangeiro.openradplugin.protocol.TlvCodec;
import io.github.gringoestrangeiro.openradplugin.session.Attachment;
import io.github.gringoestrangeiro.openradplugin.session.Provisioner;
import io.github.gringoestrangeiro.openradplugin.session.ServiceConfig;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;

public final class JoinNetwork {
    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("usage: JoinNetwork PROFILE_DIR NAME PASSWORD NODE");
        Path directory = Path.of(args[0]).toAbsolutePath().normalize();
        String name = args[1];
        char[] password = args[2].toCharArray();
        Files.createDirectories(directory);
        Identity identity = Provisioner.loadOrRegister(directory, args[3], ServiceConfig.BOOTSTRAP, ServiceConfig.PORT, s -> { });
        try (Attachment attachment = Attachment.connect(identity, ServiceConfig.PORT, identity.nodeName(), s -> { });
             NetworkJoin join = new NetworkJoin(name, password.clone(), 11, 13)) {
            var session = attachment.session();
            var membership = attachment.membership();
            session.send(join.start());
            long until = System.nanoTime() + Duration.ofSeconds(25).toNanos();
            while (!join.complete() && System.nanoTime() < until) {
                if (!session.ready(Duration.ofMillis(200))) continue;
                byte[] data = session.receive();
                switch (TlvCodec.operation(data)) {
                    case 38 -> membership.snapshot(data);
                    case 40, 41, 42 -> { }
                    default -> { }
                }
                try {
                    byte[] reply = join.handle(data, membership);
                    if (reply != null) session.send(reply);
                } catch (NetworkJoin.Refused refused) {
                    System.out.println("refused code=" + refused.code() + " " + refused.getMessage());
                    System.exit(1);
                }
            }
            System.out.println("complete=" + join.complete() + " pendingApproval=" + join.pendingApproval()
                    + " vip=" + attachment.vip().getHostAddress());
            if (!join.complete() || join.pendingApproval()) System.exit(1);
        } finally {
            java.util.Arrays.fill(password, '\0');
        }
    }
}
