package link.dabois;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ReleaseScreen extends Screen {
    public static final class Startup implements ClientModInitializer {
        @Override
        public void onInitializeClient() {
            if (updates != null) updates.check(false);
            var game = FabricLoader.getInstance().getGameDir();
            Thread.startVirtualThread(() -> {
                try {
                    boolean installed = OpenRadBridge.ensureInstalled(game);
                    OpenRadBridge.writeConfig(game);
                    if (installed) System.out.println("[DABOIS Link] Installed OpenRad networking. Restart Minecraft to use online pairing.");
                } catch (Exception e) {
                    System.err.println("[DABOIS Link] OpenRad networking install failed: " + e.getMessage());
                }
            });
        }
    }

    private static final GitHubUpdates updates = clientUpdater();
    private final Screen previous;
    private Button refresh;
    private Button install;

    public ReleaseScreen(Screen previous) {
        super(Component.literal("DABOIS Link updates"));
        this.previous = previous;
    }

    private static GitHubUpdates clientUpdater() {
        var fabric = FabricLoader.getInstance();
        try {
            var mod = fabric.getModContainer("dabois_link").orElseThrow(IOException::new);
            var paths = mod.getOrigin().getPaths();
            Path mods = fabric.getGameDir().resolve("mods").toRealPath();
            if (paths.size() != 1 || !Files.isRegularFile(paths.getFirst(), LinkOption.NOFOLLOW_LINKS)) return null;
            Path file = paths.getFirst().toRealPath();
            if (!file.getParent().equals(mods) || !file.getFileName().toString().endsWith(".jar")) return null;
            return new GitHubUpdates(file, fabric.getGameDir().resolve(HostSetup.DIRECTORY).resolve("updates"),
                    GitHubUpdates.Kind.FABRIC, "Minecraft");
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    public static String buttonText() {
        if (updates == null) return "Mod updates";
        var state = updates.state();
        if (state.restartRequired()) return "Restart for update";
        return state.available() ? "Update available" : "Mod updates";
    }

    @Override
    protected void init() {
        int x = width / 2;
        int y = height / 2;
        refresh = addRenderableWidget(Button.builder(Component.literal("Check GitHub"), button -> updates.check(true))
                .bounds(x - 121, y + 8, 120, 20).build());
        install = addRenderableWidget(Button.builder(Component.literal("Install update"), button -> updates.stage())
                .bounds(x + 1, y + 8, 120, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
                .bounds(x - 50, y + 34, 100, 20).build());
        if (updates != null) updates.check(false);
        tick();
    }

    @Override
    public void tick() {
        var status = updates == null ? null : updates.state();
        refresh.active = status != null && !status.busy() && !status.restartRequired();
        install.active = refresh.active && status.available();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int x = width / 2;
        int y = height / 2;
        String message = updates == null ? "Update this launcher-managed copy through your launcher." : updates.state().status();
        graphics.centeredText(font, title, x, y - 53, 0xffffffff);
        graphics.centeredText(font, font.plainSubstrByWidth(message, width - 16), x, y - 30, 0xffffffff);
        graphics.centeredText(font, Component.literal("The update applies after you exit the game."), x, y - 13, 0xffaaaaaa);
    }

    @Override
    public void onClose() {
        minecraft.gui.setScreen(previous);
    }
}
