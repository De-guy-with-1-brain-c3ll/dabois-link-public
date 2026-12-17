package link.dabois;

import io.github.gringoestrangeiro.openradclient.fabric.OpenRadController;
import java.io.*;
import java.net.Socket;
import java.nio.file.*;
import java.util.logging.Logger;

/** Run against an isolated Paper installation with relayUrl=none and motd=DirectCodeE2E. */
public final class DirectPaperTest {
    public static void main(String[] args) throws Exception {
        Path game = Files.createDirectories(Path.of("test-client")).toAbsolutePath();
        var direct = DirectCode.decode(args[0]);
        OpenRadBridge.writeConfig(game);
        try (var controller = new OpenRadController(game.resolve("config/openrad-client"), Logger.getLogger("test"))) {
            var field = Class.forName("io.github.gringoestrangeiro.openradclient.fabric.OpenRadClientMod")
                    .getDeclaredField("controller");
            field.setAccessible(true);
            field.set(null, controller);
            var invite = OpenRadBridge.directInvite(game, direct).connection();
            String token = Link.secret();
            String name = "Test" + token.substring(0, 8);
            try {
                Guest.request(invite, name, direct.pin().equals("0000") ? "0001" : "0000", token);
                throw new AssertionError("Wrong PIN accepted");
            } catch (IOException e) {
                if (!e.getMessage().contains("Incorrect server code")) throw e;
            }
            System.out.println("PASS wrong PIN rejected");
            Guest.request(invite, name, direct.pin(), token);
            Path saved = game.resolve(name + ".properties");
            String address = Guest.remember(invite, saved, token);
            System.out.println("PASS paired and saved");
            try (Socket socket = new Socket("127.0.0.1", Integer.parseInt(address.split(":")[1]))) {
                socket.setSoTimeout(15000);
                socket.getOutputStream().write(new byte[]{7,0,1,1,97,99,(byte)221,1,1,0});
                var in = new DataInputStream(socket.getInputStream());
                int length = 0;
                for (int shift=0; shift<28; shift+=7) {
                    int b = in.readUnsignedByte();
                    length |= (b & 127) << shift;
                    if (b < 128) break;
                }
                if (length <= 0 || length > 1048576 || !new String(in.readNBytes(length),
                        java.nio.charset.StandardCharsets.UTF_8).contains("DirectCodeE2E"))
                    throw new AssertionError("Missing server status");
                System.out.println("PASS authenticated Minecraft status over OpenRad");
            }
            try (Socket login = new Socket("127.0.0.1", Integer.parseInt(address.split(":")[1]))) {
                login.setSoTimeout(20000);
                var out = new DataOutputStream(login.getOutputStream());
                // Java 26.3 protocol 777, login intent. Test server has compression disabled.
                out.write(new byte[]{8,0,(byte)137,6,1,97,99,(byte)221,2});
                out.writeByte(18 + name.length());
                out.writeByte(0);
                out.writeByte(name.length());
                out.writeBytes(name);
                out.write(new byte[16]);
                var in = new DataInputStream(login.getInputStream());
                int length = in.readUnsignedByte();
                if (length >= 128 || in.readUnsignedByte() != 2) throw new AssertionError("Expected login success");
                in.skipNBytes(16);
                if (!name.equals(new String(in.readNBytes(in.readUnsignedByte()), java.nio.charset.StandardCharsets.UTF_8))) throw new AssertionError("Unexpected login profile");
                System.out.println("PASS Paper login success for paired profile");
            }
        }
    }
}
