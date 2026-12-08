package link.dabois.mixin;

import java.net.InetAddress;
import java.net.UnknownHostException;
import link.dabois.WorldHosting;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.server.LanServerPinger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(IntegratedServer.class)
abstract class IntegratedServerMixin {
    @ModifyArg(method = "publishServer(Lnet/minecraft/server/MinecraftServer$MultiplayerScope;I)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/network/ServerConnectionListener;startTcpServerListener(Ljava/net/InetAddress;I)V"),
            index = 0)
    private InetAddress dabois$bindVanillaToLoopback(InetAddress original) throws UnknownHostException {
        return WorldHosting.publishing((IntegratedServer) (Object) this) ? InetAddress.getByName("127.0.0.1") : original;
    }

    @Redirect(method = "publishServer(Lnet/minecraft/server/MinecraftServer$MultiplayerScope;I)Z",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/server/LanServerPinger;start()V"))
    private void dabois$skipPrivateLanAdvertisement(LanServerPinger pinger) {
        if (WorldHosting.publishing((IntegratedServer) (Object) this)) {
            ((LanPingerSocket) pinger).dabois$getSocket().close();
        } else {
            pinger.start();
        }
    }

    @Inject(method = "unpublishServer", at = @At("HEAD"))
    private void dabois$unpublish(CallbackInfoReturnable<Boolean> callback) {
        WorldHosting.close((IntegratedServer) (Object) this);
    }

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void dabois$stop(CallbackInfo callback) {
        WorldHosting.close((IntegratedServer) (Object) this);
    }
}
