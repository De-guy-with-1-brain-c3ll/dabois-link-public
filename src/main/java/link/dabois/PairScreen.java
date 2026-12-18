package link.dabois;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.Component;

public final class PairScreen extends Screen {
    private final Screen previous;
    private final Screen multiplayerParent;
    private EditBox code;
    private EditBox worldInvite;
    private EditBox manualIp;
    private EditBox manualPassword;
    private Button submit;
    private Button nextServer;
    private Component status;
    private boolean busy;
    private volatile boolean listening;
    private volatile Discovery.Listener discoveryListener;
    private volatile java.util.List<Discovery.Server> servers = java.util.List.of();
    private int serverIndex;
    private final String deviceToken = Link.secret();

    public PairScreen(Screen previous, Screen multiplayerParent) {
        super(Component.literal("Pair server"));
        this.previous = previous;
        this.multiplayerParent = multiplayerParent;
    }

    @Override
    protected void init() {
        String value = code == null ? "" : code.getValue();
        String link = worldInvite == null ? "" : worldInvite.getValue();
        String manualAddress = manualIp == null ? "" : manualIp.getValue();
        String manualSecret = manualPassword == null ? "" : manualPassword.getValue();
        worldInvite = addRenderableWidget(new EditBox(font, width / 2 - 105, height / 2 - 56,
                210, 20, Component.literal("World invite")));
        worldInvite.setMaxLength(1024);
        worldInvite.setValue(link);
        worldInvite.setHint(Component.literal("Paste world invite (optional)"));
        code = addRenderableWidget(new EditBox(font, width / 2 - 105, height / 2 - 32,
                210, 20, Component.literal("Pairing code")));
        code.setMaxLength(24);
        code.setValue(value);
        code.setHint(Component.literal("Pairing code (case-sensitive)"));
        manualIp = addRenderableWidget(new EditBox(font, width / 2 - 105, height / 2 - 8,
                210, 20, Component.literal("Manual server IP")));
        manualIp.setMaxLength(64);
        manualIp.setValue(manualAddress);
        manualIp.setHint(Component.literal("Manual server IP, e.g. 26.x.x.x (optional)"));
        manualPassword = addRenderableWidget(new EditBox(font, width / 2 - 105, height / 2 + 16,
                210, 20, Component.literal("Manual network password")));
        manualPassword.setMaxLength(256);
        manualPassword.setValue(manualSecret);
        manualPassword.setHint(Component.literal("Network password (manual backup)"));
        submit = addRenderableWidget(Button.builder(Component.literal("Pair"), button -> pair())
                .bounds(width / 2 - 105, height / 2 + 42, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
                .bounds(width / 2 + 5, height / 2 + 42, 100, 20).build());
        nextServer = addRenderableWidget(Button.builder(Component.literal("Next server"), button -> {
            var list = servers;
            if (list.size() > 1) {
                serverIndex = (Math.min(serverIndex, list.size() - 1) + 1) % list.size();
                status = null;
            }
        }).bounds(width / 2 - 105, height / 2 + 66, 210, 20).build());
        submit.active = !busy;
        startDiscovery();
        setInitialFocus(code);
    }

    private void startDiscovery() {
        if (listening) return;
        listening = true;
        Thread.startVirtualThread(() -> {
            var found = new java.util.LinkedHashMap<String, Entry>();
            while (listening) {
                try (Discovery.Listener listener = new Discovery.Listener()) {
                    discoveryListener = listener;
                    while (listening) {
                        Discovery.Server server = listener.next();
                        long now = System.currentTimeMillis();
                        found.values().removeIf(entry -> now - entry.seen > 6000);
                        if (server != null) found.put(server.fingerprint(), new Entry(server, now));
                        servers = found.values().stream().map(Entry::server).toList();
                    }
                } catch (IOException error) {
                    if (listening) {
                        try {
                            Thread.sleep(1000);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                } finally {
                    discoveryListener = null;
                }
            }
        });
    }

    private void stopDiscovery() {
        listening = false;
        Discovery.Listener listener = discoveryListener;
        if (listener != null) listener.close();
    }

    private record Entry(Discovery.Server server, long seen) {}

    @Override
    public void tick() {
        var list = servers;
        if (serverIndex >= list.size()) serverIndex = 0;
        if (nextServer != null) nextServer.active = list.size() > 1 && !busy;
    }

    @Override
    public void removed() {
        stopDiscovery();
        super.removed();
    }

    private void pair() {
        String raw = code.getValue().strip();
        DirectCode direct;
        try {
            direct = raw.length() == 7 ? DirectCode.decode(raw) : null;
        } catch (IllegalArgumentException error) {
            status = Component.literal(error.getMessage());
            return;
        }
        String entered = direct == null ? raw.toLowerCase(java.util.Locale.ROOT) : direct.pin();
        if (!entered.matches("[0-9]{4}|[a-f0-9]{24}")) {
            status = Component.literal("Enter a 7-character direct code, 4-digit PIN or admin code.");
            return;
        }
        String name = minecraft.getUser().getName();
        String worldLink = worldInvite.getValue();
        String manualIpValue = manualIp == null ? "" : manualIp.getValue().strip();
        String manualPasswordValue = manualPassword == null ? "" : manualPassword.getValue().strip();
        var list = servers;
        Discovery.Server chosen = direct == null && worldLink.isBlank() && !list.isEmpty() ? list.get(Math.min(serverIndex, list.size() - 1)) : null;
        Path game = minecraft.gameDirectory.toPath();
        busy = true;
        submit.active = false;
        status = Component.literal(chosen == null ? "Connecting…" : "Pairing with " + chosen.name() + "…");
        Thread.startVirtualThread(() -> {
            try {
                WorldInvite hosted;
                if (direct != null) {
                    hosted = OpenRadBridge.directInvite(game, direct);
                } else {
                    hosted = worldLink.isBlank() ? null : WorldInvite.decode(worldLink);
                }
                if (hosted == null && chosen != null) {
                    hosted = new WorldInvite(chosen.host(), chosen.port(), chosen.name(), chosen.fingerprint(), chosen.voicePort());
                }
                Guest.Invite invite;
                if (hosted != null) {
                    invite = hosted.connection();
                } else {
                    try {
                        invite = Guest.Invite.packaged();
                    } catch (IOException noPackaged) {
                        try {
                            var found = RelayClient.resolve(Relay.DEFAULT_URL, entered);
                            OpenRadBridge.ensureConnected(game, found.networkName(), found.networkPassword());
                            hosted = new WorldInvite(found.vip(), found.virtualPort(), found.name(), found.fingerprint(),
                                    found.voicePort(), OpenRadBridge.MARKER);
                        } catch (IOException lookupError) {
                            if (manualIpValue.isEmpty()) {
                                throw new IOException("Lookup server unavailable. Enter the server's 26.x.x.x IP and network password, then press Pair.");
                            }
                            if (!manualIpValue.matches("26(?:\\.(?:0|[1-9][0-9]{0,2})){3}")) {
                                throw new IOException("Enter the server's OpenRad 26.x.x.x IP.");
                            }
                            String secret = manualPasswordValue.isEmpty() ? OpenRadBridge.PASSWORD : manualPasswordValue;
                            OpenRadBridge.ensureConnected(game, OpenRadBridge.NETWORK, secret);
                            String fingerprint = OpenRadBridge.fingerprint(manualIpValue, 25565);
                            hosted = new WorldInvite(manualIpValue, 25565, "DABOIS", fingerprint, 24454, OpenRadBridge.MARKER);
                        }
                        invite = hosted.connection();
                    }
                }
                configureOverlay(invite);
                Path saved = storage(invite);
                String token = Files.isRegularFile(saved) ? Link.read(saved).getProperty("token") : deviceToken;
                if (token == null || !Invitations.validToken(token)) {
                    token = deviceToken;
                }
                Guest.request(invite, name, entered, token);
                if (hosted != null) hosted.remember(game);
                Guest.remember(invite, saved, token);
                if (hosted != null && entered.length() == 24) {
                    var selection = new java.util.Properties();
                    selection.setProperty("fingerprint", invite.fingerprint());
                    Link.save(game.resolve(HostSetup.DIRECTORY).resolve("admin-invite.properties"), selection);
                }
                minecraft.execute(() -> {
                    busy = false;
                    minecraft.gui.setScreen(new JoinMultiplayerScreen(multiplayerParent));
                });
            } catch (IOException | RuntimeException e) {
                minecraft.execute(() -> {
                    status = Component.literal(e.getMessage() == null ? "Pairing failed." : e.getMessage());
                    busy = false;
                    submit.active = true;
                });
            }
        });
    }

    static Path storage(Guest.Invite invite) {
        return Minecraft.getInstance().gameDirectory.toPath().resolve(HostSetup.DIRECTORY)
                .resolve("paired-" + invite.fingerprint() + ".properties");
    }

    static Guest.Invite administratorInvite() throws IOException {
        Path game = Minecraft.getInstance().gameDirectory.toPath();
        Path selection = game.resolve(HostSetup.DIRECTORY).resolve("admin-invite.properties");
        if (Files.isRegularFile(selection)) {
            String saved = Link.read(selection).getProperty("fingerprint", "");
            for (var invite : WorldInvite.saved(game)) {
                if (invite.fingerprint().equals(saved)) return invite.connection();
            }
        }
        return Guest.Invite.packaged();
    }

    public static void removeSavedServer(String address) {
        try {
            Guest.removeSavedServer(address);
        } catch (IOException e) {
            System.err.println("DABOIS could not save server removal: " + e.getMessage());
        }
    }

    public static boolean addSavedServer(ServerList servers) {
        boolean changed = false;
        try {
            Guest.Invite invite = Guest.Invite.packaged();
            configureOverlay(invite);
            changed = add(servers, invite);
        } catch (IOException | RuntimeException ignored) {
            // A generic client can join a pasted single-player world invite.
        }
        try {
            for (var invite : WorldInvite.saved(Minecraft.getInstance().gameDirectory.toPath())) {
                changed |= add(servers, invite.connection());
            }
        } catch (IOException ignored) {
            // Keep valid existing entries even when the invite folder is unavailable.
        }
        if (changed) servers.save();
        return changed;
    }

    private static boolean add(ServerList servers, Guest.Invite invite) {
        try {
            String address = Guest.resume(invite, storage(invite));
            if (address == null || servers.get(address) != null) return false;
            servers.add(new ServerData(invite.name(), address, ServerData.Type.OTHER), false);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static void configureOverlay(Guest.Invite invite) {
        EmbeddedZeroTier.startClient(Minecraft.getInstance().gameDirectory.toPath()
                .resolve(HostSetup.DIRECTORY), invite.overlay());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, height / 2 - 90, 0xffffffff);
        Component shown = status;
        if (shown == null) {
            var list = servers;
            if (list.isEmpty()) {
                shown = Component.literal("Searching for a server on your LAN or relay…");
            } else {
                var server = list.get(Math.min(serverIndex, list.size() - 1));
                shown = Component.literal("Found " + server.name() + " · " + server.host() + " · enter code");
            }
        }
        graphics.centeredText(font, shown.getString().length() > 85
                ? shown.getString().substring(0, 82) + "…" : shown.getString(),
                width / 2, height / 2 - 71, 0xffffffff);
        String network = EmbeddedZeroTier.status();
        if (!network.isEmpty()) {
            graphics.centeredText(font, font.plainSubstrByWidth(network, width - 16),
                    width / 2, height / 2 + 90, 0xffaaaaaa);
        }
    }

    @Override
    public void onClose() {
        if (!busy) {
            minecraft.gui.setScreen(previous);
        }
    }
}
