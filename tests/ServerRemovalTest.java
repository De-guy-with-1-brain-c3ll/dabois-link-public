package link.dabois;

import java.net.*;
import java.nio.file.*;

public final class ServerRemovalTest {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        Path first = root.resolve("first.properties");
        Path second = root.resolve("second.properties");
        var a = new Guest.Invite("localhost", 25565, "DABOIS", "a".repeat(64));
        var b = new Guest.Invite("localhost", 25565, "DABOIS", "b".repeat(64));
        if (args.length == 1) {
            String token = Link.secret();
            String address = Guest.remember(a, first, token);
            String other = Guest.remember(b, second, Link.secret());
            Guest.removeSavedServer("example.org:25565");
            if (!address.equals(Guest.resume(a, first))) throw new AssertionError("Unrelated removal");
            Guest.removeSavedServer(address);
            if (Guest.resume(a, first) != null || !other.equals(Guest.resume(b, second)))
                throw new AssertionError("Wrong entry removed");
            if (!token.equals(Link.read(first).getProperty("token"))) throw new AssertionError("Token lost");
            try (var port = new ServerSocket(Integer.parseInt(address.split(":")[1]), 1,
                    InetAddress.getByName("127.0.0.1"))) {
                System.out.println("PASS removed server stayed deleted and port was released");
            }
        } else {
            if (Guest.resume(a, first) != null || Guest.resume(b, second) == null)
                throw new AssertionError("Deletion did not survive restart");
            String address = Guest.remember(a, first, Link.read(first).getProperty("token"));
            if (!address.equals(Guest.resume(a, first))) throw new AssertionError("Re-pair failed");
            System.out.println("PASS fresh process, other server retained, explicit re-pair");
        }
    }
}
