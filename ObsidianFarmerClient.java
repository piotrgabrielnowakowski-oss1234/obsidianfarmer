package pl.obsidianfarmer;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

public class ObsidianFarmerClient implements ClientModInitializer {
    public static FarmerConfig CONFIG;
    public static final FarmerController CONTROLLER = new FarmerController();
    private static KeyMapping openMenu;

    @Override
    public void onInitializeClient() {
        CONFIG = FarmerConfig.load();

        openMenu = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.obsidianfarmer.menu",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_O,
                "category.obsidianfarmer"));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (openMenu.consumeClick()) {
                if (mc.screen == null) mc.setScreen(new FarmerScreen());
            }
            CONTROLLER.tick(mc);
        });

        // Mały status w lewym górnym rogu, gdy mod pracuje
        HudRenderCallback.EVENT.register((graphics, tickCounter) -> {
            Minecraft mc = Minecraft.getInstance();
            if (!CONFIG.showHud || !CONTROLLER.isRunning() || mc.options.hideGui) return;
            graphics.drawString(mc.font, "§5[ObsidianFarmer] §f" + CONTROLLER.getStatus(), 4, 4, 0xFFFFFF);
            graphics.drawString(mc.font, "§7Sesja: §f" + CONTROLLER.getSessionCollected()
                    + " §7| Cykle: §f" + CONTROLLER.getCycles(), 4, 14, 0xFFFFFF);
        });
    }
}
