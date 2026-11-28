package pl.obsidianfarmer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Maszyna stanów:
 * WALK_TO_PORTAL -> IN_PORTAL -> ARRIVED -> MINING -> COLLECTING -> HOMING -> AFTER_HOME
 *   -> (WALK_TO_CHEST -> OPEN_CHEST -> DEPOSITING -> DEPOSIT_DONE) -> WALK_TO_PORTAL ...
 * EMERGENCY_HOME: ucieczka z dowolnego stanu (gracz w pobliżu / niskie HP / brak kilofa).
 */
public class FarmerController {

    public enum State {
        IDLE, WALK_TO_PORTAL, IN_PORTAL, ARRIVED, MINING, COLLECTING, HOMING, AFTER_HOME,
        WALK_TO_CHEST, OPEN_CHEST, DEPOSITING, DEPOSIT_DONE, EMERGENCY_HOME, EATING
    }

    private static final double REACH = 4.3;
    private static final int SCAN_RADIUS = 5;

    private State state = State.IDLE;
    private State resumeState;
    private String status = "Zatrzymany";
    private int timer;

    private BlockPos origin;
    private BlockPos target;
    private int targetTicks;
    private BlockPos farTarget;
    private int farTicks;
    private boolean retriedSkipped;
    private int dropTargetId = -1;
    private int dropTicks;
    private final Set<BlockPos> skipped = new HashSet<>();
    private final Set<Integer> ignoredDrops = new HashSet<>();

    private int obsidianBeforeCycle;
    private int sessionCollected;
    private int cycles;
    private boolean stopAfterDeposit;
    private int openAttempts;
    private int depositClicks;
    private String emergencyReason;

    private Vec3 stuckCheckPos;
    private int stuckStrikes;

    private int prevSlot;
    private ResourceKey<Level> lastDim;
    private int graceTicks;
    private int nullTicks;
    private boolean homeClicked;
    private int homeMenuTicks;
    private int homeClickTimer;
    private int foodAtEatStart;
    private boolean warnedNoFood;

    // ------------------------------------------------------------------ API

    public boolean isRunning() { return state != State.IDLE; }
    public String getStatus() { return status; }
    public State getState() { return state; }
    public int getSessionCollected() { return sessionCollected; }
    public int getCycles() { return cycles; }

    public void start(Minecraft mc) {
        FarmerConfig cfg = ObsidianFarmerClient.CONFIG;
        if (mc.player == null || mc.level == null) return;
        if (!cfg.portalSet) { status = "Najpierw ustaw portal"; return; }
        if (!cfg.chestSet) { status = "Najpierw ustaw skrzynię"; return; }
        if (cfg.homeName == null || cfg.homeName.isBlank()) { status = "Ustaw nazwę home"; return; }

        // W multiplayerze gra otwiera menu pauzy po alt-tabie, co zatrzymałoby bota.
        mc.options.pauseOnLostFocus = false;

        sessionCollected = 0;
        cycles = 0;
        stopAfterDeposit = false;
        msg(mc, "§aStart.");
        if (mc.level.dimension() == Level.NETHER) setState(State.ARRIVED, "Start w Netherze");
        else setState(State.WALK_TO_PORTAL, "Idę do portalu");
    }

    public void stop(String reason) {
        Minecraft mc = Minecraft.getInstance();
        releaseKeys(mc);
        if (state != State.IDLE) msg(mc, "§cStop: §f" + reason);
        state = State.IDLE;
        status = "Zatrzymany: " + reason;
    }

    // ------------------------------------------------------------------ tick

    public void tick(Minecraft mc) {
        if (state == State.IDLE) return;
        // Podczas zmiany wymiaru gracz/świat bywa chwilowo null: czekamy, nie wyłączamy
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            if (++nullTicks > 20 * 30) stop("rozłączono");
            return;
        }
        nullTicks = 0;
        LocalPlayer p = mc.player;
        FarmerConfig cfg = ObsidianFarmerClient.CONFIG;

        // Po zmianie wymiaru przez 3 s ignoruj HP/graczy (gra podaje wtedy dziwne wartości)
        if (mc.level.dimension() != lastDim) { lastDim = mc.level.dimension(); graceTicks = 60; }
        boolean loading = mc.screen instanceof ReceivingLevelScreen;
        if (graceTicks > 0 && !loading) graceTicks--;
        timer++;

        if (graceTicks == 0 && p.isDeadOrDying()) { stop("śmierć"); return; }

        if (state != State.EMERGENCY_HOME && graceTicks == 0) {
            String danger = checkDanger(mc, cfg);
            if (danger != null) { emergency(mc, danger); return; }
        }

        // Jeśli portal odbił nas z powrotem do overworldu, zacznij cykl od nowa
        if ((state == State.ARRIVED || state == State.MINING || state == State.COLLECTING)
                && mc.level.dimension() != Level.NETHER) {
            releaseKeys(mc);
            setState(State.WALK_TO_PORTAL, "Wróciłem do overworldu, idę do portalu");
            return;
        }

        // Jedz, gdy brakuje 2 udek (głód <= 16 z 20)
        if (cfg.autoEat && canPauseForFood() && p.getFoodData().getFoodLevel() <= 16) {
            int food = findFood(p);
            if (food < 0 && !warnedNoFood) {
                msg(mc, "§eJestem głodny, ale nie mam jedzenia w hotbarze (1-9)!");
                warnedNoFood = true;
            }
            if (food >= 0) {
                warnedNoFood = false;
                releaseKeys(mc);
                resumeState = state;
                prevSlot = p.getInventory().selected;
                p.getInventory().selected = food;
                foodAtEatStart = p.getFoodData().getFoodLevel();
                setState(State.EATING, "Jem");
                return;
            }
        }

        switch (state) {
            case WALK_TO_PORTAL -> tickWalkToPortal(mc, p, cfg);
            case IN_PORTAL -> tickInPortal(mc, p);
            case ARRIVED -> tickArrived(mc, p, cfg);
            case MINING -> tickMining(mc, p, cfg);
            case COLLECTING -> tickCollecting(mc, p);
            case HOMING -> tickHoming(mc, cfg);
            case AFTER_HOME -> tickAfterHome(mc, p, cfg);
            case WALK_TO_CHEST -> tickWalkToChest(mc, p, cfg);
            case OPEN_CHEST -> tickOpenChest(mc, p, cfg);
            case DEPOSITING -> tickDepositing(mc, p);
            case DEPOSIT_DONE -> tickDepositDone(mc, p);
            case EMERGENCY_HOME -> tickEmergency(mc, cfg);
            case EATING -> tickEating(mc, p);
            default -> { }
        }
    }

    // ------------------------------------------------------------------ stany

    private void tickWalkToPortal(Minecraft mc, LocalPlayer p, FarmerConfig cfg) {
        if (mc.level.dimension() == Level.NETHER) { setState(State.ARRIVED, "W Netherze"); return; }
        BlockPos portal = cfg.portalPos();
        if (isInPortal(mc, p)) { releaseKeys(mc); setState(State.IN_PORTAL, "Czekam na teleport"); return; }
        Vec3 dest = new Vec3(portal.getX() + 0.5, p.getY(), portal.getZ() + 0.5);
        if (horizontalDist(p, dest) > 64) { stop("portal jest ponad 64 bloki od miejsca /home"); return; }
        if (!walkTowards(mc, p, dest, false)) stop("utknąłem w drodze do portalu");
    }

    private void tickInPortal(Minecraft mc, LocalPlayer p) {
        releaseKeys(mc);
        if (mc.level.dimension() == Level.NETHER) { setState(State.ARRIVED, "W Netherze, ładuję chunki"); return; }
        if (!isInPortal(mc, p) && timer > 20) { setState(State.WALK_TO_PORTAL, "Wypadłem z portalu, wracam"); return; }
        if (timer > 20 * 20) stop("portal nie przeniósł mnie do Netheru");
    }

    private void tickArrived(Minecraft mc, LocalPlayer p, FarmerConfig cfg) {
        releaseKeys(mc);
        // Czekaj, aż zniknie ekran ładowania i chunk pod graczem się wczyta
        if (mc.screen instanceof ReceivingLevelScreen || !mc.level.hasChunkAt(p.blockPosition())) {
            timer = 0;
            status = "Ładuję Nether...";
            return;
        }
        // Krótko: trzeba zniszczyć portal, zanim gra odeśle nas z powrotem
        if (timer < Math.min(cfg.arrivalDelayTicks, 10)) return;

        BlockPos here = p.blockPosition();
        int nearby = 0;
        for (BlockPos pos : BlockPos.betweenClosed(here.offset(-SCAN_RADIUS, -SCAN_RADIUS, -SCAN_RADIUS),
                here.offset(SCAN_RADIUS, SCAN_RADIUS, SCAN_RADIUS))) {
            if (mc.level.getBlockState(pos).is(Blocks.OBSIDIAN)) nearby++;
        }
        if (nearby == 0) {
            // Chunki mogą dochodzić z opóźnieniem: próbuj do 5 s
            status = "Szukam obsydianu...";
            if (timer < 100) return;
            stop("brak obsydianu przy portalu");
            return;
        }
        origin = here;
        skipped.clear();
        ignoredDrops.clear();
        retriedSkipped = false;
        target = null;
        obsidianBeforeCycle = countObsidian(p);
        if (nearby > cfg.maxObsidianNearby) {
            emergency(mc, "za dużo obsydianu wokół (" + nearby + "), to chyba czyjś portal/budowla");
            return;
        }
        if (!equipPickaxe(p, cfg)) { emergency(mc, "brak sprawnego kilofa (diament/netherite)"); return; }
        setState(State.MINING, "Kopię portal (" + nearby + " bloków)");
    }

    private void tickMining(Minecraft mc, LocalPlayer p, FarmerConfig cfg) {
        // Twardy limit: po 60 s kopania i tak idziemy dalej
        if (timer > 20 * 60) { releaseKeys(mc); setState(State.COLLECTING, "Zbieram dropy"); return; }
        if (target == null || !mc.level.getBlockState(target).is(Blocks.OBSIDIAN)) {
            target = pickTarget(mc, p, true);
            targetTicks = 0;
            if (target == null) {
                BlockPos far = pickTarget(mc, p, false);
                // Podchodź tylko do bloków tuż poza zasięgiem; dalsze to nie portal
                if (far != null && p.getEyePosition().distanceTo(Vec3.atCenterOf(far)) > 7.0) far = null;
                if (far == null) {
                    // Druga próba dla bloków pominiętych po timeoucie (raz na cykl)
                    if (!retriedSkipped && !skipped.isEmpty()) {
                        retriedSkipped = true;
                        skipped.clear();
                        return;
                    }
                    releaseKeys(mc);
                    setState(State.COLLECTING, "Zbieram dropy");
                    return;
                }
                if (!far.equals(farTarget)) { farTarget = far.immutable(); farTicks = 0; }
                // Max 3 s podchodzenia do jednego bloku, potem go pomijamy
                if (++farTicks > 60 || !walkTowards(mc, p, Vec3.atCenterOf(far), true)) {
                    skipped.add(farTarget);
                    farTarget = null;
                    stuckStrikes = 0;
                    releaseMovement(mc);
                }
                return;
            }
        }
        releaseMovement(mc);
        if (!equipPickaxe(p, cfg)) { emergency(mc, "kilof zużyty / brak kilofa"); return; }

        targetTicks++;
        if (targetTicks > 20 * 15) { skipped.add(target.immutable()); target = null; return; }

        Vec3 center = Vec3.atCenterOf(target);
        lookAt(p, center);
        mc.gameMode.continueDestroyBlock(target, faceToward(p.getEyePosition(), center));
        p.swing(InteractionHand.MAIN_HAND);
    }

    private void tickCollecting(Minecraft mc, LocalPlayer p) {
        FarmerConfig cfg = ObsidianFarmerClient.CONFIG;
        List<ItemEntity> drops = mc.level.getEntitiesOfClass(ItemEntity.class,
                AABB.ofSize(Vec3.atCenterOf(origin), cfg.collectRadius * 2.0, 14, cfg.collectRadius * 2.0),
                e -> e.getItem().is(Items.OBSIDIAN) && !ignoredDrops.contains(e.getId())
                        && !mc.level.getFluidState(e.blockPosition()).is(FluidTags.LAVA)
                        && e.getY() > origin.getY() - 6);
        // Item z ostatniego bloku pojawia się u klienta z opóźnieniem, więc
        // "brak dropów" sprawdzamy dopiero po 0,75 s. Max 6 s zbierania.
        if (drops.isEmpty()) {
            releaseMovement(mc);
            if (timer > 10) finishCycle(mc, p);
            return;
        }
        // Dłuższy limit, bo zbiera też obsydian leżący dalej (do collectRadius bloków)
        if (timer > 20 * 8) { finishCycle(mc, p); return; }

        ItemEntity nearest = null;
        double best = Double.MAX_VALUE;
        for (ItemEntity e : drops) {
            double d = e.distanceToSqr(p);
            if (d < best) { best = d; nearest = e; }
        }
        if (nearest.getId() != dropTargetId) { dropTargetId = nearest.getId(); dropTicks = 0; }
        status = "Zbieram obsydian (" + drops.size() + " w pobliżu)";
        // Skradanie zostaje: portal może wisieć nad lawą.
        // Max 4 s na jeden item; jeśli nie da się dojść, pomiń go i zbieraj resztę.
        if (++dropTicks > 80 || !walkTowards(mc, p, nearest.position(), true)) {
            ignoredDrops.add(nearest.getId());
            dropTargetId = -1;
            stuckStrikes = 0;
            releaseMovement(mc);
        }
    }

    private void finishCycle(Minecraft mc, LocalPlayer p) {
        releaseKeys(mc);
        FarmerConfig cfg = ObsidianFarmerClient.CONFIG;
        int got = Math.max(0, countObsidian(p) - obsidianBeforeCycle);
        sessionCollected += got;
        cycles++;
        cfg.totalCollected += got;
        cfg.save();
        if (cfg.sessionLimit > 0 && sessionCollected >= cfg.sessionLimit) stopAfterDeposit = true;
        sendHome(mc, cfg);
        msg(mc, "§7Wysyłam §f/home§7, domek: §f" + cfg.homeName.trim() + " §7(+" + got + " obsydianu)");
        setState(State.HOMING, "/home (+" + got + " obsydianu)");
    }

    private void tickHoming(Minecraft mc, FarmerConfig cfg) {
        releaseKeys(mc);
        if (mc.level.dimension() != Level.NETHER) {
            if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
            setState(State.AFTER_HOME, "W domu");
            return;
        }
        if (!handleHomeMenu(mc, cfg)) return;
        if (timer == 20 * 15) sendHome(mc, cfg); // drugi raz, gdyby pierwszy nie przeszedł (cooldown)
        if (timer > 20 * 40) stop("/home nie zadziałał");
    }

    /**
     * Na serwerach z menu domków (/home otwiera GUI) klika domek o nazwie z ustawień.
     * @return false, jeśli trzeba przerwać (stop)
     */
    private boolean handleHomeMenu(Minecraft mc, FarmerConfig cfg) {
        LocalPlayer p = mc.player;
        AbstractContainerMenu menu = p.containerMenu;
        if (menu == p.inventoryMenu) { homeMenuTicks = 0; return true; }

        homeMenuTicks++;
        if (homeClicked) {
            // Po kliknięciu zamknij menu, jeśli serwer sam tego nie zrobił
            if (timer - homeClickTimer > 20) p.closeContainer();
            return true;
        }
        if (homeMenuTicks < 5) return true; // poczekaj, aż przyjdą przedmioty

        String wanted = cfg.homeName.trim().toLowerCase();
        int size = menu.slots.size() - 36; // bez ekwipunku gracza
        int exact = -1, partial = -1;
        for (int i = 0; i < size; i++) {
            ItemStack st = menu.slots.get(i).getItem();
            if (st.isEmpty()) continue;
            String name = st.getHoverName().getString().replaceAll("§.", "").trim().toLowerCase();
            if (name.equals(wanted)) { exact = i; break; }
            if (partial < 0 && !wanted.isEmpty() && name.contains(wanted)) partial = i;
        }
        int slot = exact >= 0 ? exact : partial;
        if (slot < 0) {
            if (homeMenuTicks > 40) {
                p.closeContainer();
                stop("w menu domków nie ma \"" + cfg.homeName + "\" - wpisz w menu moda np. Domek #2");
                return false;
            }
            return true;
        }
        mc.gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, ClickType.PICKUP, p);
        homeClicked = true;
        homeClickTimer = timer;
        msg(mc, "§7Klikam domek: §f" + menu.slots.get(slot).getItem().getHoverName().getString());
        return true;
    }

    private void tickAfterHome(Minecraft mc, LocalPlayer p, FarmerConfig cfg) {
        releaseKeys(mc);
        if (timer < 10) return;
        boolean deposit = stopAfterDeposit
                || countObsidian(p) >= cfg.depositThreshold
                || freeSlots(p) <= 1;
        if (deposit && countObsidian(p) > 0) setState(State.WALK_TO_CHEST, "Idę do skrzyni");
        else if (stopAfterDeposit) stop("osiągnięto limit sesji (" + sessionCollected + ")");
        else setState(State.WALK_TO_PORTAL, "Idę do portalu");
    }

    private void tickWalkToChest(Minecraft mc, LocalPlayer p, FarmerConfig cfg) {
        Vec3 chest = Vec3.atCenterOf(cfg.chestPos());
        if (p.getEyePosition().distanceTo(chest) <= 3.5) {
            releaseKeys(mc);
            openAttempts = 0;
            setState(State.OPEN_CHEST, "Otwieram skrzynię");
            return;
        }
        if (horizontalDist(p, chest) > 64) { stop("skrzynia jest ponad 64 bloki od miejsca /home"); return; }
        if (!walkTowards(mc, p, chest, false)) stop("utknąłem w drodze do skrzyni");
    }

    private void tickOpenChest(Minecraft mc, LocalPlayer p, FarmerConfig cfg) {
        if (p.containerMenu != p.inventoryMenu) {
            depositClicks = 0;
            setState(State.DEPOSITING, "Odkładam obsydian");
            return;
        }
        if (timer % 20 == 1) {
            if (openAttempts >= 4) { stop("nie mogę otworzyć skrzyni"); return; }
            BlockPos pos = cfg.chestPos();
            Vec3 center = Vec3.atCenterOf(pos);
            lookAt(p, center);
            Direction face = faceToward(p.getEyePosition(), center);
            Vec3 hit = center.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, pos, false));
            p.swing(InteractionHand.MAIN_HAND);
            openAttempts++;
        }
    }

    private void tickDepositing(Minecraft mc, LocalPlayer p) {
        AbstractContainerMenu menu = p.containerMenu;
        if (menu == p.inventoryMenu) { setState(State.DEPOSIT_DONE, "Sprawdzam"); return; }
        if (timer % 2 != 0) return;

        int size = menu.slots.size();
        int found = -1;
        // Ostatnie 36 slotów w każdym kontenerze to ekwipunek gracza
        for (int i = size - 36; i < size; i++) {
            if (menu.slots.get(i).getItem().is(Items.OBSIDIAN)) { found = i; break; }
        }
        if (found < 0 || depositClicks > 45) {
            p.closeContainer();
            setState(State.DEPOSIT_DONE, "Sprawdzam");
            return;
        }
        mc.gameMode.handleInventoryMouseClick(menu.containerId, found, 0, ClickType.QUICK_MOVE, p);
        depositClicks++;
    }

    private void tickDepositDone(Minecraft mc, LocalPlayer p) {
        if (timer < 10) return; // poczekaj na synchronizację z serwerem
        if (countObsidian(p) > 0) { stop("skrzynia pełna"); return; }
        if (stopAfterDeposit) { stop("osiągnięto limit sesji (" + sessionCollected + ")"); return; }
        setState(State.WALK_TO_PORTAL, "Idę do portalu");
    }

    private void tickEmergency(Minecraft mc, FarmerConfig cfg) {
        releaseKeys(mc);
        if (mc.level.dimension() != Level.NETHER) {
            if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
            stop(emergencyReason);
            return;
        }
        if (!handleHomeMenu(mc, cfg)) return;
        if (timer == 20 * 10) sendHome(mc, cfg);
        if (timer > 20 * 30) stop(emergencyReason + " (a /home nie zadziałał!)");
    }

    private void tickEating(Minecraft mc, LocalPlayer p) {
        mc.options.keyUse.setDown(true);
        // Zacznij jeść bezpośrednio (działa też bez fokusu okna), ponawiaj gdy przerwane
        if (!p.isUsingItem() && timer % 10 == 1) {
            mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
        }
        if (p.getFoodData().getFoodLevel() > foodAtEatStart || timer > 100) {
            mc.options.keyUse.setDown(false);
            p.getInventory().selected = prevSlot;
            State back = resumeState;
            setState(back, status);
            status = "Wracam do: " + back;
        }
    }

    // ------------------------------------------------------------------ bezpieczeństwo

    private String checkDanger(Minecraft mc, FarmerConfig cfg) {
        LocalPlayer p = mc.player;
        if (p.getHealth() < cfg.minHealth) return "niskie HP (" + (int) p.getHealth() + ")";
        if (cfg.playerRange > 0) {
            for (AbstractClientPlayer other : mc.level.players()) {
                if (other == p) continue;
                String name = other.getGameProfile().getName();
                if (cfg.friends.stream().anyMatch(f -> f.equalsIgnoreCase(name))) continue;
                if (other.distanceTo(p) <= cfg.playerRange) return "gracz w pobliżu: " + name;
            }
        }
        return null;
    }

    private void emergency(Minecraft mc, String reason) {
        releaseKeys(mc);
        if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        emergencyReason = reason;
        if (mc.level.dimension() == Level.NETHER) {
            msg(mc, "§cUCIECZKA: §f" + reason);
            sendHome(mc, ObsidianFarmerClient.CONFIG);
            setState(State.EMERGENCY_HOME, "Ucieczka: " + reason);
        } else {
            stop(reason);
        }
    }

    private boolean canPauseForFood() {
        return switch (state) {
            case MINING, COLLECTING, WALK_TO_PORTAL, WALK_TO_CHEST, AFTER_HOME, ARRIVED -> true;
            default -> false;
        };
    }

    // ------------------------------------------------------------------ kopanie

    private BlockPos pickTarget(Minecraft mc, LocalPlayer p, boolean inReachOnly) {
        ClientLevel level = mc.level;
        Vec3 eye = p.getEyePosition();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-SCAN_RADIUS, -SCAN_RADIUS, -SCAN_RADIUS),
                origin.offset(SCAN_RADIUS, SCAN_RADIUS, SCAN_RADIUS))) {
            if (!level.getBlockState(pos).is(Blocks.OBSIDIAN)) continue;
            if (skipped.contains(pos) || !isSafeToMine(level, p, pos)) continue;
            double dist = eye.distanceTo(Vec3.atCenterOf(pos));
            if (inReachOnly && dist > REACH) continue;
            // Najbliższe najpierw (szybko niszczy portal), blok pod nogami na końcu
            double score = dist + (pos.equals(p.blockPosition().below()) ? 10 : 0);
            if (score < bestScore) { bestScore = score; best = pos.immutable(); }
        }
        return best;
    }

    private boolean isSafeToMine(ClientLevel level, LocalPlayer p, BlockPos pos) {
        for (Direction d : Direction.values()) {
            if (level.getFluidState(pos.relative(d)).is(FluidTags.LAVA)) return false;
        }
        // Blok pod nogami: kop tylko, jeśli niżej jest coś stałego
        if (pos.equals(p.blockPosition().below())) {
            BlockPos under = pos.below();
            if (level.getBlockState(under).isAir() || level.getFluidState(under).is(FluidTags.LAVA)) return false;
        }
        return true;
    }

    private boolean equipPickaxe(LocalPlayer p, FarmerConfig cfg) {
        Inventory inv = p.getInventory();
        if (isGoodPickaxe(inv.getItem(inv.selected), cfg)) return true;
        for (int i = 0; i < 9; i++) {
            if (isGoodPickaxe(inv.getItem(i), cfg)) { inv.selected = i; return true; }
        }
        return false;
    }

    private boolean isGoodPickaxe(ItemStack s, FarmerConfig cfg) {
        if (!(s.is(Items.DIAMOND_PICKAXE) || s.is(Items.NETHERITE_PICKAXE))) return false;
        return s.getMaxDamage() - s.getDamageValue() > cfg.minDurability;
    }

    // ------------------------------------------------------------------ ruch

    /** @return false, jeśli utknął */
    private boolean walkTowards(Minecraft mc, LocalPlayer p, Vec3 dest, boolean sneak) {
        double dx = dest.x - p.getX(), dz = dest.z - p.getZ();
        p.setYRot((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        p.setXRot(15f);
        mc.options.keyUp.setDown(true);
        // Skradanie w Netherze: nie spadniesz z krawędzi do lawy
        // Skradaj się tylko, gdy przed tobą jest dziura albo lawa w pobliżu; inaczej idź normalnie (3x szybciej)
        mc.options.keyShift.setDown(sneak && dangerAhead(mc, p, dx, dz));
        mc.options.keyJump.setDown(p.horizontalCollision && p.onGround());

        if (stuckCheckPos == null) stuckCheckPos = p.position();
        if (timer % 40 == 0) {
            if (p.position().distanceTo(stuckCheckPos) < 0.3) stuckStrikes++;
            else stuckStrikes = 0;
            stuckCheckPos = p.position();
        }
        return stuckStrikes < 3;
    }

    private boolean dangerAhead(Minecraft mc, LocalPlayer p, double dx, double dz) {
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-3) return true;
        BlockPos feet = p.blockPosition();
        // Lawa w promieniu 2 bloków = ostrożnie
        for (BlockPos b : BlockPos.betweenClosed(feet.offset(-2, -2, -2), feet.offset(2, 1, 2))) {
            if (mc.level.getFluidState(b).is(FluidTags.LAVA)) return true;
        }
        // Dziura przed nami (sprawdzamy 0,7 i 1,4 bloku do przodu)
        for (double step : new double[]{0.7, 1.4}) {
            BlockPos ahead = BlockPos.containing(p.getX() + dx / len * step, p.getY() - 0.5, p.getZ() + dz / len * step);
            if (mc.level.getBlockState(ahead).isAir() && mc.level.getBlockState(ahead.below()).isAir()) return true;
        }
        return false;
    }

    private void lookAt(LocalPlayer p, Vec3 v) {
        Vec3 eye = p.getEyePosition();
        double dx = v.x - eye.x, dy = v.y - eye.y, dz = v.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        p.setYRot((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        p.setXRot((float) -Math.toDegrees(Math.atan2(dy, h)));
    }

    private static Direction faceToward(Vec3 eye, Vec3 center) {
        double dx = eye.x - center.x, dy = eye.y - center.y, dz = eye.z - center.z;
        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        if (ay >= ax && ay >= az) return dy > 0 ? Direction.UP : Direction.DOWN;
        if (ax >= az) return dx > 0 ? Direction.EAST : Direction.WEST;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static double horizontalDist(LocalPlayer p, Vec3 v) {
        double dx = v.x - p.getX(), dz = v.z - p.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static boolean isInPortal(Minecraft mc, LocalPlayer p) {
        BlockPos b = p.blockPosition();
        return mc.level.getBlockState(b).is(Blocks.NETHER_PORTAL)
                || mc.level.getBlockState(b.above()).is(Blocks.NETHER_PORTAL);
    }

    private void releaseMovement(Minecraft mc) {
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        mc.options.keyShift.setDown(false);
    }

    private void releaseKeys(Minecraft mc) {
        releaseMovement(mc);
        mc.options.keyUse.setDown(false);
        mc.options.keyAttack.setDown(false);
    }

    // ------------------------------------------------------------------ ekwipunek

    private static int countObsidian(LocalPlayer p) {
        int n = 0;
        for (ItemStack s : p.getInventory().items) if (s.is(Items.OBSIDIAN)) n += s.getCount();
        return n;
    }

    private static int freeSlots(LocalPlayer p) {
        int n = 0;
        for (ItemStack s : p.getInventory().items) if (s.isEmpty()) n++;
        return n;
    }

    private static int findFood(LocalPlayer p) {
        for (int i = 0; i < 9; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (s.get(DataComponents.FOOD) == null) continue;
            // Chorus teleportuje, reszta truje
            if (s.is(Items.CHORUS_FRUIT) || s.is(Items.ROTTEN_FLESH) || s.is(Items.SPIDER_EYE)
                    || s.is(Items.POISONOUS_POTATO) || s.is(Items.PUFFERFISH) || s.is(Items.SUSPICIOUS_STEW)) continue;
            return i;
        }
        return -1;
    }

    // ------------------------------------------------------------------ pomocnicze

    private void sendHome(Minecraft mc, FarmerConfig cfg) {
        // Serwer otwiera menu domków; właściwy domek klika handleHomeMenu()
        homeClicked = false;
        homeMenuTicks = 0;
        mc.player.connection.sendCommand("home");
    }

    private void setState(State s, String newStatus) {
        state = s;
        status = newStatus;
        timer = 0;
        stuckStrikes = 0;
        stuckCheckPos = null;
    }

    private static void msg(Minecraft mc, String text) {
        if (mc.player != null) mc.player.displayClientMessage(Component.literal("§5[ObsidianFarmer] §r" + text), false);
    }
}
