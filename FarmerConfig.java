package pl.obsidianfarmer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Ustawienia zapisywane w .minecraft/config/obsidianfarmer.json */
public class FarmerConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("obsidianfarmer.json");

    /** Nazwa domku do kliknięcia w menu /home, np. "Domek #2". */
    public String homeName = "Domek #1";

    public boolean chestSet = false;
    public int chestX, chestY, chestZ;

    public boolean portalSet = false;
    public int portalX, portalY, portalZ;

    /** Idź do skrzyni, gdy w ekwipunku jest co najmniej tyle obsydianu. */
    public int depositThreshold = 64;
    /** Zatrzymaj po zebraniu tylu sztuk w sesji (0 = bez limitu). */
    public int sessionLimit = 0;
    /** Inny gracz bliżej niż tyle bloków = ucieczka /home i STOP (0 = wyłączone). */
    public int playerRange = 64;
    /** HP poniżej tej wartości = ucieczka (20 = pełne serca). */
    public float minHealth = 10f;
    /** Minimalna pozostała wytrzymałość kilofa. */
    public int minDurability = 50;
    /** Ile ticków czekać po wejściu do Netheru (ładowanie chunków). 20 ticków = 1 s. */
    public int arrivalDelayTicks = 40;
    /** Jeśli wokół portalu jest więcej obsydianu, to raczej nie jest świeży portal: STOP. */
    public int maxObsidianNearby = 40;
    /** Gracze, których mod ignoruje przy wykrywaniu. */
    public List<String> friends = new ArrayList<>();
    /** Z jakiej odległości od portalu zbierać leżący obsydian (bloki). */
    public int collectRadius = 10;
    public boolean showHud = true;
    public boolean autoEat = true;

    public long totalCollected = 0;

    public BlockPos chestPos() { return chestSet ? new BlockPos(chestX, chestY, chestZ) : null; }
    public BlockPos portalPos() { return portalSet ? new BlockPos(portalX, portalY, portalZ) : null; }

    public void setChest(BlockPos p) { chestSet = true; chestX = p.getX(); chestY = p.getY(); chestZ = p.getZ(); }
    public void setPortal(BlockPos p) { portalSet = true; portalX = p.getX(); portalY = p.getY(); portalZ = p.getZ(); }

    public static FarmerConfig load() {
        if (Files.exists(FILE)) {
            try (Reader r = Files.newBufferedReader(FILE)) {
                FarmerConfig c = GSON.fromJson(r, FarmerConfig.class);
                if (c != null) {
                    if (c.friends == null) c.friends = new ArrayList<>();
                    return c;
                }
            } catch (Exception e) {
                System.err.println("[ObsidianFarmer] Nie udało się wczytać configu: " + e);
            }
        }
        FarmerConfig c = new FarmerConfig();
        c.save();
        return c;
    }

    public void save() {
        try {
            Files.createDirectories(FILE.getParent());
            try (Writer w = Files.newBufferedWriter(FILE)) {
                GSON.toJson(this, w);
            }
        } catch (Exception e) {
            System.err.println("[ObsidianFarmer] Nie udało się zapisać configu: " + e);
        }
    }
}
