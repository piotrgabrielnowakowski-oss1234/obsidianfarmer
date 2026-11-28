package pl.obsidianfarmer;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.function.IntConsumer;

public class FarmerScreen extends Screen {
    private static final int ROW = 24;

    private String feedback = "";
    private int labelX, boxX, top;

    public FarmerScreen() {
        super(Component.literal("Obsidian Farmer"));
    }

    @Override
    protected void init() {
        FarmerConfig cfg = ObsidianFarmerClient.CONFIG;
        int cx = width / 2;
        labelX = cx - 150;
        boxX = cx + 10;
        top = Math.max(30, height / 2 - 120);

        EditBox home = new EditBox(font, boxX, top, 140, 18, Component.literal("home"));
        home.setMaxLength(32);
        home.setValue(cfg.homeName);
        home.setResponder(s -> { cfg.homeName = s.trim(); cfg.save(); });
        addRenderableWidget(home);

        numberBox(top + ROW, cfg.depositThreshold, v -> cfg.depositThreshold = Math.max(1, v));
        numberBox(top + ROW * 2, cfg.sessionLimit, v -> cfg.sessionLimit = Math.max(0, v));
        numberBox(top + ROW * 3, cfg.playerRange, v -> cfg.playerRange = Math.max(0, v));

        addRenderableWidget(Button.builder(Component.literal("Ustaw skrzynię (na którą patrzysz)"), b -> setChest())
                .bounds(cx - 150, top + ROW * 4, 300, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Ustaw portal (na który patrzysz)"), b -> setPortal())
                .bounds(cx - 150, top + ROW * 5, 300, 20).build());

        addRenderableWidget(Button.builder(Component.literal("§aSTART"), b -> {
            ObsidianFarmerClient.CONTROLLER.start(minecraft);
            if (ObsidianFarmerClient.CONTROLLER.isRunning()) onClose();
            else feedback = "§c" + ObsidianFarmerClient.CONTROLLER.getStatus();
        }).bounds(cx - 150, top + ROW * 6 + 6, 145, 20).build());

        addRenderableWidget(Button.builder(Component.literal("§cSTOP"), b ->
                ObsidianFarmerClient.CONTROLLER.stop("ręcznie"))
                .bounds(cx + 5, top + ROW * 6 + 6, 145, 20).build());

        addRenderableWidget(Button.builder(Component.literal("HUD: " + (cfg.showHud ? "WŁ" : "WYŁ")), b -> {
            cfg.showHud = !cfg.showHud;
            cfg.save();
            b.setMessage(Component.literal("HUD: " + (cfg.showHud ? "WŁ" : "WYŁ")));
        }).bounds(cx - 150, top + ROW * 7 + 6, 145, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Auto-jedzenie: " + (cfg.autoEat ? "WŁ" : "WYŁ")), b -> {
            cfg.autoEat = !cfg.autoEat;
            cfg.save();
            b.setMessage(Component.literal("Auto-jedzenie: " + (cfg.autoEat ? "WŁ" : "WYŁ")));
        }).bounds(cx + 5, top + ROW * 7 + 6, 145, 20).build());
    }

    private void numberBox(int y, int value, IntConsumer setter) {
        EditBox box = new EditBox(font, boxX, y, 140, 18, Component.empty());
        box.setMaxLength(7);
        box.setValue(String.valueOf(value));
        box.setFilter(s -> s.isEmpty() || s.chars().allMatch(Character::isDigit));
        box.setResponder(s -> {
            if (s.isEmpty()) return;
            setter.accept(Integer.parseInt(s));
            ObsidianFarmerClient.CONFIG.save();
        });
        addRenderableWidget(box);
    }

    private BlockPos lookedAtBlock() {
        HitResult hit = minecraft.hitResult;
        if (hit instanceof BlockHitResult bhr && hit.getType() == HitResult.Type.BLOCK) return bhr.getBlockPos();
        return null;
    }

    private void setChest() {
        BlockPos pos = lookedAtBlock();
        if (pos == null || minecraft.level == null) { feedback = "§cNie patrzysz na żaden blok (zamknij menu, spójrz, otwórz)"; return; }
        BlockState st = minecraft.level.getBlockState(pos);
        if (!(st.getBlock() instanceof ChestBlock || st.getBlock() instanceof BarrelBlock
                || st.getBlock() instanceof ShulkerBoxBlock)) {
            feedback = "§cTo nie jest skrzynia / beczka / shulker";
            return;
        }
        ObsidianFarmerClient.CONFIG.setChest(pos);
        ObsidianFarmerClient.CONFIG.save();
        feedback = "§aSkrzynia ustawiona";
    }

    private void setPortal() {
        BlockPos pos = lookedAtBlock();
        if (pos == null || minecraft.level == null) { feedback = "§cNie patrzysz na żaden blok (zamknij menu, spójrz, otwórz)"; return; }
        if (!minecraft.level.getBlockState(pos).is(Blocks.NETHER_PORTAL)) {
            feedback = "§cPatrz na fioletowy środek portalu, nie na ramę";
            return;
        }
        ObsidianFarmerClient.CONFIG.setPortal(pos);
        ObsidianFarmerClient.CONFIG.save();
        feedback = "§aPortal ustawiony";
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        super.render(g, mouseX, mouseY, delta);
        FarmerConfig cfg = ObsidianFarmerClient.CONFIG;
        FarmerController ctl = ObsidianFarmerClient.CONTROLLER;
        int white = 0xFFFFFF;

        g.drawCenteredString(font, "§5§lObsidian Farmer", width / 2, top - 20, white);

        g.drawString(font, "Domek (np. Domek #2):", labelX, top + 5, white);
        g.drawString(font, "Odkładaj przy ≥ obsydianu:", labelX, top + ROW + 5, white);
        g.drawString(font, "Limit sesji (0 = brak):", labelX, top + ROW * 2 + 5, white);
        g.drawString(font, "Zasięg wykr. graczy (0 = wył):", labelX, top + ROW * 3 + 5, white);

        int y = top + ROW * 8 + 14;
        String chest = cfg.chestSet ? cfg.chestX + ", " + cfg.chestY + ", " + cfg.chestZ : "§cnie ustawiona";
        String portal = cfg.portalSet ? cfg.portalX + ", " + cfg.portalY + ", " + cfg.portalZ : "§cnie ustawiony";
        g.drawString(font, "§7Skrzynia: §f" + chest + "   §7Portal: §f" + portal, labelX, y, white);

        String color = ctl.isRunning() ? "§a" : "§c";
        g.drawString(font, "§7Status: " + color + ctl.getStatus(), labelX, y + 12, white);
        g.drawString(font, "§7Sesja: §f" + ctl.getSessionCollected() + "  §7Cykle: §f" + ctl.getCycles()
                + "  §7Łącznie: §f" + cfg.totalCollected, labelX, y + 24, white);
        if (!feedback.isEmpty()) g.drawString(font, feedback, labelX, y + 36, white);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
