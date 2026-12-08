package link.dabois.mixin;

import link.dabois.WorldHostingScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PauseScreen.class)
abstract class PauseHostingMixin extends Screen {
    protected PauseHostingMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void dabois$addHostWorld(CallbackInfo callback) {
        if (!((PauseScreen) (Object) this).showsPauseMenu() || minecraft.getSingleplayerServer() == null) return;
        addRenderableWidget(Button.builder(Component.literal("Host World"), button ->
                minecraft.gui.setScreen(new WorldHostingScreen(this))).bounds(8, 8, 90, 20).build());
    }
}
