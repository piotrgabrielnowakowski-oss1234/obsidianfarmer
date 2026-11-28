package pl.obsidianfarmer.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pl.obsidianfarmer.FarmerController;
import pl.obsidianfarmer.ObsidianFarmerClient;

/**
 * Vanilla co tick wywołuje continueAttack(false), gdy nie trzymasz LPM,
 * a to przerywa kopanie. Podczas kopania przez bota blokujemy to.
 */
@Mixin(Minecraft.class)
public class MinecraftMixin {
    @Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
    private void obsidianfarmer$continueAttack(boolean leftClick, CallbackInfo ci) {
        if (ObsidianFarmerClient.CONTROLLER.getState() == FarmerController.State.MINING) {
            ci.cancel();
        }
    }
}
