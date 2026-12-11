package pl.ahflipper;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AhFlipper implements ClientModInitializer {

    enum State { IDLE, OPEN_AH, SCAN, WAIT_CONFIRM, AFTER_BUY, SELL_PREP, SELL_CMD }

    private FlipConfig cfg;
    private Pattern pricePattern;
    private KeyBinding toggleKey;
    private KeyBinding reloadKey;

    private boolean enabled = false;
    private State state = State.IDLE;
    private int wait = 0, timeout = 0, pages = 0;
    private double spent = 0;

    private Item pendingItem;
    private int countBefore;
    private double pendingSellPerUnit;

    @Override
    public void onInitializeClient() {
        loadCfg();
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("Włącz/wyłącz AH Flipper", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_R, "AH Flipper"));
        reloadKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("Przeładuj config", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, "AH Flipper"));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void loadCfg() {
        cfg = FlipConfig.load();
        pricePattern = Pattern.compile(cfg.priceRegex);
    }

    private void msg(MinecraftClient mc, String s) {
        if (mc.player != null) mc.player.sendMessage(Text.literal("[AHF] " + s), true);
        if (cfg.verbose) System.out.println("[AHF] " + s);
    }

    private void stop(MinecraftClient mc, String why) {
        enabled = false;
        state = State.IDLE;
        msg(mc, "STOP: " + why);
    }

    private boolean serverOk(MinecraftClient mc) {
        if (cfg.serverAddress == null || cfg.serverAddress.isEmpty()) return true;
        var e = mc.getCurrentServerEntry();
        return e != null && e.address.toLowerCase().contains(cfg.serverAddress.toLowerCase());
    }

    private void tick(MinecraftClient mc) {
        while (reloadKey.wasPressed()) { loadCfg(); msg(mc, "Config przeładowany"); }
        while (toggleKey.wasPressed()) {
            enabled = !enabled;
            state = State.IDLE; wait = 0; pages = 0;
            msg(mc, enabled ? "WŁĄCZONY" : "WYŁĄCZONY");
        }
        if (!enabled || mc.player == null || mc.interactionManager == null) return;
        if (wait > 0) { wait--; return; }
        if (!serverOk(mc)) { stop(mc, "zły serwer"); return; }
        if (spent >= cfg.maxSessionSpend) { stop(mc, "limit wydatków osiągnięty"); return; }

        switch (state) {
            case IDLE -> {
                mc.player.networkHandler.sendChatCommand(cfg.ahCommand);
                state = State.OPEN_AH;
                timeout = cfg.guiTimeoutTicks;
                wait = cfg.actionDelayTicks;
            }
            case OPEN_AH -> {
                if (mc.currentScreen instanceof GenericContainerScreen) {
                    state = State.SCAN; pages = 0; wait = cfg.actionDelayTicks;
                } else if (--timeout <= 0) {
                    state = State.IDLE; wait = cfg.refreshTicks;
                }
            }
            case SCAN -> scan(mc);
            case WAIT_CONFIRM -> {
                if (mc.currentScreen instanceof GenericContainerScreen gs) {
                    click(mc, gs.getScreenHandler(), cfg.confirmSlot);
                }
                state = State.AFTER_BUY; wait = cfg.actionDelayTicks;
            }
            case AFTER_BUY -> {
                mc.player.closeHandledScreen();
                state = State.SELL_PREP; wait = cfg.actionDelayTicks * 2;
            }
            case SELL_PREP -> {
                if (count(mc, pendingItem) <= countBefore) { // zakup się nie udał
                    msg(mc, "Zakup nieudany, pomijam");
                    state = State.IDLE; wait = cfg.refreshTicks; return;
                }
                if (!selectInHotbar(mc, pendingItem)) { state = State.IDLE; wait = cfg.refreshTicks; return; }
                state = State.SELL_CMD; wait = cfg.actionDelayTicks;
            }
            case SELL_CMD -> {
                ItemStack held = mc.player.getMainHandStack();
                if (held.getItem() == pendingItem) {
                    double price = Math.round(pendingSellPerUnit * held.getCount());
                    String cmd = cfg.sellCommand.replace("{price}", String.valueOf((long) price));
                    mc.player.networkHandler.sendChatCommand(cmd);
                    msg(mc, "Wystawiono: " + cmd);
                }
                state = State.IDLE; wait = cfg.cooldownAfterSellTicks;
            }
        }
    }

    private void scan(MinecraftClient mc) {
        if (!(mc.currentScreen instanceof GenericContainerScreen gs)) { state = State.IDLE; wait = cfg.refreshTicks; return; }
        GenericContainerScreenHandler h = gs.getScreenHandler();
        int size = h.getRows() * 9;

        for (int i = 0; i < size; i++) {
            ItemStack st = h.getSlot(i).getStack();
            if (st.isEmpty()) continue;
            String id = Registries.ITEM.getId(st.getItem()).toString();
            FlipConfig.ItemCfg ic = cfg.find(id);
            if (ic == null) continue;

            double listed = parsePrice(st);
            if (listed < 0) continue;
            double perUnit = cfg.listedPriceIsPerStack ? listed / Math.max(1, st.getCount()) : listed;
            if (perUnit > ic.maxBuyPerUnit) continue;

            double total = cfg.listedPriceIsPerStack ? listed : listed * st.getCount();
            if (spent + total > cfg.maxSessionSpend) continue;

            pendingItem = st.getItem();
            pendingSellPerUnit = ic.sellPerUnit;
            countBefore = count(mc, pendingItem);
            spent += total;
            msg(mc, "Kupuję " + st.getCount() + "x " + id + " za " + (long) total);
            click(mc, h, i);
            if (cfg.confirmSlot >= 0) { state = State.WAIT_CONFIRM; } else { state = State.AFTER_BUY; }
            wait = cfg.actionDelayTicks;
            return;
        }

        if (cfg.nextPageSlot >= 0 && pages < cfg.maxPages) {
            pages++;
            click(mc, h, cfg.nextPageSlot);
            wait = cfg.actionDelayTicks;
            return;
        }
        mc.player.closeHandledScreen();
        state = State.IDLE; wait = cfg.refreshTicks; pages = 0;
    }

    private void click(MinecraftClient mc, GenericContainerScreenHandler h, int slot) {
        mc.interactionManager.clickSlot(h.syncId, slot, 0, SlotActionType.PICKUP, mc.player);
    }

    private double parsePrice(ItemStack st) {
        LoreComponent lore = st.get(DataComponentTypes.LORE);
        if (lore == null) return -1;
        for (Text line : lore.lines()) {
            Matcher m = pricePattern.matcher(line.getString());
            if (m.find()) {
                try {
                    String s = m.group(1).toLowerCase().replace(" ", "").replace(",", "");
                    double mult = 1;
                    if (s.endsWith("k")) { mult = 1_000; s = s.substring(0, s.length() - 1); }
                    else if (s.endsWith("m")) { mult = 1_000_000; s = s.substring(0, s.length() - 1); }
                    return Double.parseDouble(s) * mult;
                } catch (NumberFormatException ignored) {}
            }
        }
        return -1;
    }

    private int count(MinecraftClient mc, Item item) {
        int c = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getStack(i);
            if (s.getItem() == item) c += s.getCount();
        }
        return c;
    }

    private boolean selectInHotbar(MinecraftClient mc, Item item) {
        var inv = mc.player.getInventory();
        for (int i = 0; i < 9; i++) {
            if (inv.getStack(i).getItem() == item) { inv.setSelectedSlot(i); return true; }
        }
        for (int i = 9; i < 36; i++) {
            if (inv.getStack(i).getItem() == item) {
               mc.interactionManager.clickSlot(mc.player.playerScreenHandler.syncId, i, 0, SlotActionType.SWAP, mc.player);
inv.setSelectedSlot(0);
                return true;
            }
        }
        return false;
    }
}
