package link.dabois.mixin;

import java.net.DatagramSocket;
import net.minecraft.client.server.LanServerPinger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LanServerPinger.class)
public interface LanPingerSocket {
    @Accessor("socket")
    DatagramSocket dabois$getSocket();
}
