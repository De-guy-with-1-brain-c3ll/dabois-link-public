package link.dabois;

import java.io.IOException;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;

public final class WorldHostingScreen extends Screen {
    private final Screen previous;
    private EditBox address;
    private EditBox port;
    private String savedAddress = WorldHosting.defaultAddress();
    private String savedPort = "25576";
    private String status = "Use your LAN address; remote players connect through the DABOIS relay.";
    private boolean busy;

    public WorldHostingScreen(Screen previous) {
        super(Component.literal("Host World"));
        this.previous = previous;
    }

    @Override
    protected void init() {
        int x = width / 2;
        int y = height / 2;
        var server = minecraft.getSingleplayerServer();
        var session = WorldHosting.active(server);
        if (session == null) {
            address = addRenderableWidget(new EditBox(font, x - 116, y - 18, 170, 20, Component.literal("Address for friends")));
            address.setMaxLength(253);
            address.setValue(savedAddress);
            address.setResponder(value -> savedAddress = value);
            port = addRenderableWidget(new EditBox(font, x + 61, y - 18, 55, 20, Component.literal("Port")));
            port.setMaxLength(5);
            port.setValue(savedPort);
            port.setResponder(value -> savedPort = value);
            address.setEditable(!busy);
            port.setEditable(!busy);
            button("Start hosting", x - 65, y + 16, 130, () -> start(server)).active = !busy;
        } else {
            button("Copy world invite", x - 116, y - 22, 113, () -> copyInvite(session));
            button("Copy pairing code", x + 3, y - 22, 113, () -> copyCode(session, false));
            button("New pairing code", x - 116, y + 3, 113, () -> copyCode(session, true));
            button("Stop hosting", x + 3, y + 3, 113, () -> stop(server));
        }
        button("Back to game", x - 65, y + 49, 130, this::onClose);
    }

    private Button button(String label, int x, int y, int width, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(label), button -> action.run())
                .bounds(x, y, width, 20).build());
    }

    private void start(IntegratedServer server) {
        if (server == null || busy) return;
        if (server.isPublished()) {
            status = "Close existing LAN sharing before hosting through DABOIS.";
            return;
        }
        int selectedPort;
        try {
            selectedPort = HostSetup.port(savedPort);
        } catch (IllegalArgumentException e) {
            status = "Enter a port from 1 to 65535.";
            return;
        }
        String host = savedAddress.strip();
        String owner = minecraft.getUser().getName();
        var game = minecraft.gameDirectory.toPath();
        busy = true;
        status = "Starting your world’s private listener…";
        rebuildWidgets();
        Thread.startVirtualThread(() -> {
            try {
                var prepared = WorldHosting.prepare(game, server, host, selectedPort, owner);
                minecraft.execute(() -> finishStart(server, prepared));
            } catch (Exception e) {
                minecraft.execute(() -> fail(e));
            }
        });
    }

    private void finishStart(IntegratedServer server, WorldHosting.Prepared prepared) {
        busy = false;
        if (minecraft.getSingleplayerServer() != server || minecraft.gui.screen() != this) return;
        try {
            String pairing = WorldHosting.start(server, prepared).host().invitations.code();
            status = "Hosting. Player code " + pairing + ". Players on your LAN or online through the relay pair with just this code.";
            rebuildWidgets();
        } catch (Exception e) {
            fail(e);
        }
    }

    private void copyInvite(WorldHosting.Session session) {
        try {
            minecraft.keyboardHandler.setClipboard(session.invite().encode());
            status = "World invite copied. Send it with the player pairing code.";
        } catch (IOException e) {
            fail(e);
        }
    }

    private void copyCode(WorldHosting.Session session, boolean rotate) {
        try {
            var invitations = session.host().invitations;
            String pairing = rotate ? invitations.rotate() : invitations.code();
            minecraft.keyboardHandler.setClipboard(pairing);
            status = "Player code " + pairing + " copied.";
        } catch (IOException e) {
            fail(e);
        }
    }

    private void stop(IntegratedServer server) {
        if (server != null) server.unpublishServer();
        status = "Hosting stopped. You can continue playing this world.";
        rebuildWidgets();
    }

    private void fail(Exception error) {
        busy = false;
        status = error.getMessage() == null ? "Could not start hosting this world." : error.getMessage();
        if (minecraft.gui.screen() == this) rebuildWidgets();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int x = width / 2;
        int y = height / 2;
        graphics.centeredText(font, title, x, y - 62, 0xffffffff);
        graphics.centeredText(font, font.plainSubstrByWidth(status, width - 12), x, y - 43, 0xffffffff);
        if (WorldHosting.active(minecraft.getSingleplayerServer()) == null) {
            graphics.text(font, "Address for friends", x - 116, y - 30, 0xffc8c8c8);
            graphics.text(font, "Port", x + 61, y - 30, 0xffc8c8c8);
        }
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(previous);
    }
}
