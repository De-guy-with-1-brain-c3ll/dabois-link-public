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
    private Button submit;
    private Component status = Component.literal("Enter the player or admin code from your host.");
    private boolean busy;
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
        worldInvite = addRenderableWidget(new EditBox(font, width / 2 - 105, height / 2 - 29,
                210, 20, Component.literal("World invite")));
        worldInvite.setMaxLength(1024);
        worldInvite.setValue(link);
        worldInvite.setHint(Component.literal("Paste world invite (optional)"));
        code = addRenderableWidget(new EditBox(font, width / 2 - 105, height / 2 + 1,
                210, 20, Component.literal("Pairing code")));
        code.setMaxLength(24);
        code.setValue(value);
        code.setHint(Component.literal("Pairing code"));
        submit = addRenderableWidget(Button.builder(Component.literal("Pair"), button -> pair())
                .bounds(width / 2 - 105, height / 2 + 30, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
                .bounds(width / 2 + 5, height / 2 + 30, 100, 20).build());
        submit.active = !busy;
        setInitialFocus(code);
    }

    private void pair() {
        String entered = code.getValue().strip().toLowerCase(java.util.Locale.ROOT);
        if (!entered.matches("[0-9]{4}|[a-f0-9]{24}")) {
            status = Component.literal("Use all four player-code digits or the full admin code.");
            return;
        }
        String name = minecraft.getUser().getName();
        String worldLink = worldInvite.getValue();
        Path game = minecraft.gameDirectory.toPath();
        busy = true;
        submit.active = false;
        status = Component.literal("Connecting…");
        Thread.startVirtualThread(() -> {
            try {
                WorldInvite hosted = worldLink.isBlank() ? null : WorldInvite.decode(worldLink);
                Guest.Invite invite = hosted == null ? Guest.Invite.packaged() : hosted.connection();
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
        graphics.centeredText(font, title, width / 2, height / 2 - 69, 0xffffffff);
        graphics.centeredText(font, status.getString().length() > 85
                ? status.getString().substring(0, 82) + "…" : status.getString(),
                width / 2, height / 2 - 47, 0xffffffff);
        String network = EmbeddedZeroTier.status();
        if (!network.isEmpty()) {
            graphics.centeredText(font, font.plainSubstrByWidth(network, width - 16),
                    width / 2, height / 2 + 61, 0xffaaaaaa);
        }
    }

    @Override
    public void onClose() {
        if (!busy) {
            minecraft.gui.setScreen(previous);
        }
    }
}
