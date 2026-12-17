package link.dabois;

import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.world.Difficulty;

public final class ServerCommands {
    private static volatile Host host;

    public static void start(DedicatedServer server) {
        start(server, difficulty -> server.setDifficulty(difficulty, true));
    }

    static void start(DedicatedServer server, Consumer<Difficulty> setDifficulty) {
        start(server, setDifficulty, null);
    }

    static void start(DedicatedServer server, Consumer<Difficulty> setDifficulty,
                      java.util.function.Supplier<String> vipSupply) {
        Path directory = server.getServerDirectory();
        Path config = directory.resolve(HostSetup.DIRECTORY);
        Path settings = config.resolve("server.properties");
        if (Files.notExists(settings)) {
            return;
        }
        String address = server.getLocalIp();
        try {
            boolean offline = !server.usesAuthentication();
            if (offline && !privateOfflineBackend(address, settings)) {
                System.err.println("DABOIS Link requires a loopback Minecraft listener in offline mode.");
                return;
            }
            host = new Host(config, address.isBlank() ? "127.0.0.1" : address, server.getPort(),
                    name -> offline && operator(directory.resolve("ops.json"), name), server, setDifficulty, vipSupply);
            System.out.println("DABOIS Link listening on TCP " + host.port());
            System.out.println("DABOIS Link protocols: DAB013 and DAB2 (legacy)");
            System.out.println("DABOIS admin pairing code (one use, 15 minutes): " + host.invitations.administratorCode());
            Host started = host;
            String initial = started.playerCode(started.invitations.code());
            System.out.println("DABOIS player pairing code: " + initial);
            if (vipSupply != null && initial.length() == 4) {
                Thread.startVirtualThread(() -> {
                    try {
                        for (int i = 0; i < 90; i++) {
                            Thread.sleep(1000);
                            if (host != started) return;
                            String direct = started.playerCode(started.invitations.code());
                            if (direct.length() == 7) {
                                System.out.println("DABOIS direct player code (case-sensitive): " + direct);
                                return;
                            }
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    } catch (IOException e) {
                        System.err.println("Request the current player code with dablink code.");
                    }
                });
            }
        } catch (Exception e) {
            System.err.println("DABOIS Link could not start: " + e.getMessage());
        }
    }

    private static boolean privateOfflineBackend(String address, Path settings) throws IOException {
        if (address.equals("127.0.0.1") || address.equals("::1")) {
            return true;
        }
        if (!address.matches("[0-9.]+") || !InetAddress.getByName(address).isSiteLocalAddress()) {
            return false;
        }
        return Boolean.parseBoolean(Link.read(settings).getProperty("allowPrivateUpstream", "false"));
    }

    private static boolean operator(Path path, String name) {
        // Use the persisted list so privileges changed in game are reflected in pairing.
        try (var reader = Files.newBufferedReader(path)) {
            for (var entry : JsonParser.parseReader(reader).getAsJsonArray()) {
                if (entry.getAsJsonObject().get("name").getAsString().equalsIgnoreCase(name)) {
                    return true;
                }
            }
            return false;
        } catch (java.nio.file.NoSuchFileException e) {
            return false;
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    public static void stop() {
        Host current = host;
        host = null;
        if (current != null) {
            current.close();
        }
    }

    static String console(String[] args) {
        Host current = host;
        if (current == null) {
            return "DABOIS Link is unavailable. Check the startup log.";
        }
        if (args.length == 0) {
            return "Use dablink code or dablink admin-code.";
        }
        try {
            return switch (args[0]) {
                case "code" -> "Player pairing code: " + current.playerCode(current.invitations.code());
                case "admin-code" -> "One-time admin pairing code: " + current.invitations.administratorCode();
                case "rotate" -> "New player pairing code: " + current.playerCode(current.invitations.rotate());
                case "approve" -> {
                    if (args.length != 3) yield "Use dablink approve <player> <device>.";
                    current.invitations.approve(args[1], args[2]);
                    yield "Approved this device for " + args[1] + ".";
                }
                case "revoke" -> {
                    if (args.length != 2) yield "Use dablink revoke <player>.";
                    current.revoke(args[1]);
                    yield "Revoked pairing for " + args[1] + ".";
                }
                default -> "Use dablink code, admin-code, rotate, approve, or revoke.";
            };
        } catch (IOException e) {
            return e.getMessage();
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("dablink")
                .requires(source -> source.getEntity() == null && source.getServer().isDedicatedServer()
                        && Commands.<CommandSourceStack>hasPermission(Commands.LEVEL_OWNERS).test(source))
                .then(Commands.literal("code").executes(c -> run(c.getSource(), invitations ->
                        "Shared server code: " + invitations.code() + " (valid for up to 15 minutes).")))
                .then(Commands.literal("admin-code").executes(c -> run(c.getSource(), invitations ->
                        "Admin pairing code (one use, 15 minutes): " + invitations.administratorCode())))
                .then(Commands.literal("rotate").executes(c -> run(c.getSource(), invitations ->
                        "New shared server code: " + invitations.rotate() + " (valid for 15 minutes).")))
                .then(Commands.literal("approve").then(Commands.argument("player", StringArgumentType.word())
                        .then(Commands.argument("device", StringArgumentType.word()).executes(c ->
                                run(c.getSource(), invitations -> {
                                    String name = StringArgumentType.getString(c, "player");
                                    invitations.approve(name, StringArgumentType.getString(c, "device"));
                                    return "Approved this device for " + name + ".";
                                })))))
                .then(Commands.literal("revoke").then(Commands.argument("player", StringArgumentType.word())
                        .executes(c -> run(c.getSource(), invitations -> {
                            String name = StringArgumentType.getString(c, "player");
                            host.revoke(name);
                            return "Revoked pairing for " + name + ".";
                        })))));
    }

    private static int run(CommandSourceStack source, Action action) {
        Host current = host;
        if (current == null) {
            source.sendFailure(Component.literal("DABOIS Link is unavailable. Check the startup log."));
            return 0;
        }
        try {
            String result = action.run(current.invitations);
            source.sendSuccess(() -> Component.literal(result), false);
            return 1;
        } catch (IOException e) {
            source.sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private interface Action {
        String run(Invitations invitations) throws IOException;
    }
}
