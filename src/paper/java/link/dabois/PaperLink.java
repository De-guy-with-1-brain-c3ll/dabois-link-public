package link.dabois;

import net.minecraft.server.dedicated.DedicatedServer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class PaperLink extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void onServerLoad(ServerLoadEvent event) {
        if (event.getType() != ServerLoadEvent.LoadType.STARTUP) {
            return;
        }
        try {
            var server = getServer();
            DedicatedServer minecraft = (DedicatedServer) server.getClass().getMethod("getServer").invoke(server);
            ServerCommands.start(minecraft, difficulty -> {
                var paperDifficulty = org.bukkit.Difficulty.valueOf(difficulty.name());
                server.getWorlds().forEach(world -> world.setDifficulty(paperDifficulty));
            });
        } catch (ReflectiveOperationException | ClassCastException e) {
            getLogger().severe("DABOIS Link could not access the Paper 26.3 server: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        ServerCommands.stop();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender)) {
            sender.sendMessage("Use the local server console to display pairing codes.");
        } else {
            sender.sendMessage(ServerCommands.console(args));
        }
        return true;
    }
}
