package pl.ahflipper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class FlipConfig {
    public static class ItemCfg {
        public String id;
        public double maxBuyPerUnit;   // kupuj gdy cena za 1 szt. <= tej wartości
        public double sellPerUnit;     // wystaw po tej cenie za 1 szt.
        public ItemCfg() {}
        public ItemCfg(String id, double buy, double sell) { this.id = id; this.maxBuyPerUnit = buy; this.sellPerUnit = sell; }
    }

    // Pusty string = bez sprawdzania serwera. Domyślnie tylko legenda.gg.
    public String serverAddress = "legenda.gg";

    public String ahCommand = "ah";                    // komenda otwierająca rynek (bez /)
    public String sellCommand = "ah sell {price}";     // {price} = cena całego stacka w ręce
    public String priceRegex = "(?i)cena:?\\s*\\$?\\s*([0-9][0-9 ,.]*[kKmM]?)"; // DOPASUJ do lore na serwerze
    public boolean listedPriceIsPerStack = true;       // true: cena w lore dotyczy całego stacka

    public int confirmSlot = -1;        // slot przycisku "potwierdź" po kliknięciu oferty (-1 = brak)
    public int nextPageSlot = -1;       // slot "następna strona" (-1 = tylko 1 strona)
    public int maxPages = 3;

    public int actionDelayTicks = 6;    // opóźnienie między akcjami (20 ticków = 1 s)
    public int refreshTicks = 40;       // przerwa między skanami rynku
    public int guiTimeoutTicks = 60;    // ile czekać na otwarcie GUI
    public int cooldownAfterSellTicks = 20;

    public double maxSessionSpend = 1_000_000; // limit wydatków na sesję
    public boolean verbose = true;

    public List<ItemCfg> items = new ArrayList<>(List.of(
            new ItemCfg("minecraft:diamond", 80, 120),
            new ItemCfg("minecraft:netherite_ingot", 900, 1200)
    ));

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Path path() { return FabricLoader.getInstance().getConfigDir().resolve("ahflipper.json"); }

    public static FlipConfig load() {
        try {
            Path p = path();
            if (Files.exists(p)) return GSON.fromJson(Files.readString(p), FlipConfig.class);
            FlipConfig c = new FlipConfig();
            Files.writeString(p, GSON.toJson(c));
            return c;
        } catch (Exception e) {
            e.printStackTrace();
            return new FlipConfig();
        }
    }

    public ItemCfg find(String id) {
        for (ItemCfg i : items) if (i.id.equals(id)) return i;
        return null;
    }
}
