package link.dabois;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer.MultiplayerScope;
import net.minecraft.world.level.storage.LevelResource;

public final class WorldHosting {
    private static final ThreadLocal<IntegratedServer> PRIVATE_PUBLISH = new ThreadLocal<>();
    private static Session active;

    record Prepared(Path directory, WorldInvite invite, String owner) {}
    record Session(IntegratedServer world, Host host, WorldInvite invite) {}

    private WorldHosting() {}

    static String defaultAddress() {
        try {
            var addresses = NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                    .filter(address -> address instanceof Inet4Address && !address.isLoopbackAddress()).toList();
            return addresses.stream().filter(address -> address.getAddress()[0] == 26).findFirst()
                    .or(() -> addresses.stream().filter(InetAddress::isSiteLocalAddress).findFirst())
                    .orElse(InetAddress.getLoopbackAddress()).getHostAddress();
        } catch (SocketException e) {
            return "127.0.0.1";
        }
    }

    static Prepared prepare(Path game, IntegratedServer world, String address, int port, String owner) throws Exception {
        String name = world.getWorldData().getLevelName();
        if (name.isBlank()) name = "DABOIS world";
        if (name.length() > 64) name = name.substring(0, 64);
        new WorldInvite(address, port, name, "0".repeat(64));
        String identity = world.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize() + "\n" + owner.toLowerCase(Locale.ROOT);
        String key = Link.HEX.formatHex(Link.digest(identity.getBytes(StandardCharsets.UTF_8)));
        Path directory = game.resolve(HostSetup.DIRECTORY).resolve("hosted-worlds").resolve(key);
        var settings = new Properties();
        settings.setProperty("name", name);
        try (var interfaces = NetworkInterface.networkInterfaces()) {
            if (interfaces.flatMap(NetworkInterface::inetAddresses).anyMatch(ip -> ip.getHostAddress().equals(address))) {
                settings.setProperty("listenAddress", address);
            }
        }
        Path config = directory.resolve("server.properties");
        if (java.nio.file.Files.isRegularFile(config)) {
            String previous = Link.read(config).getProperty("password");
            if (previous != null) settings.setProperty("password", previous);
        }
        String fingerprint = HostSetup.prepare(directory, settings, port);
        return new Prepared(directory, new WorldInvite(address, port, name, fingerprint), owner);
    }

    static synchronized Session active(IntegratedServer server) {
        return active != null && active.world == server ? active : null;
    }

    static synchronized Session start(IntegratedServer server, Prepared prepared) throws Exception {
        if (active != null || server.isPublished()) {
            throw new IOException("This world is already open. Close existing LAN sharing before hosting with DABOIS.");
        }
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        int port;
        try (var available = new ServerSocket(0, 1, loopback)) {
            port = available.getLocalPort();
        }
        var host = new Host(prepared.directory, loopback.getHostAddress(), port, prepared.owner::equalsIgnoreCase);
        boolean published = false;
        try {
            PRIVATE_PUBLISH.set(server);
            published = server.publishServer(MultiplayerScope.LAN, port);
            if (!published) throw new IOException("Minecraft could not open this world for DABOIS.");
            active = new Session(server, host, prepared.invite);
            return active;
        } finally {
            PRIVATE_PUBLISH.remove();
            if (!published) host.close();
        }
    }

    public static boolean publishing(IntegratedServer server) {
        return PRIVATE_PUBLISH.get() == server;
    }

    public static synchronized void close(IntegratedServer server) {
        var session = active(server);
        if (session != null) {
            active = null;
            session.host.close();
        }
    }
}
