package pl.autoench;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.tooltip.TooltipType;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import org.lwjgl.glfw.GLFW;
import pl.autoench.mixin.HandledScreenAccessor;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Properties;
import java.util.regex.*;

public class AutoEnch implements ClientModInitializer {
    private static final Pattern PERCENT = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*%");

    private double target = 49;
    private String keyword = "obraż";
    private int delay = 10;
    private int maxClicks = 100;

    private int swordSlot = -1;
    private int buttonSlot = -1;
    private boolean running;
    private boolean waiting;
    private String before = "";
    private String title = "";
    private int timer, waited, clicks;

    @Override
    public void onInitializeClient() {
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!(screen instanceof HandledScreen<?>)) return;
            ScreenKeyboardEvents.afterKeyPress(screen).register((s, key, scan, mods) -> {
                Slot slot = ((HandledScreenAccessor) s).autoench$getFocusedSlot();
                if (key == GLFW.GLFW_KEY_O && slot != null) {
                    swordSlot = slot.id;
                    say(client, "Zapisano miecz");
                } else if (key == GLFW.GLFW_KEY_K) {
                    if (running) stop(client, "Wyłączone");
                    else if (slot == null || swordSlot < 0) say(client, "Najpierw O na mieczu, potem K na przycisku");
                    else {
                        load();
                        buttonSlot = slot.id;
                        title = s.getTitle().getString();
                        running = true;
                        waiting = false;
                        timer = waited = clicks = 0;
                        say(client, "Start, cel: " + target + "%");
                    }
                }
            });
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        load();
    }

    private void tick(MinecraftClient client) {
        if (!running) return;
        if (client.player == null || client.world == null) {
            running = false;
            return;
        }
        if (!(client.currentScreen instanceof HandledScreen<?> screen)
                || !screen.getTitle().getString().equals(title)) {
            if (++waited > 60) stop(client, "Stop: okno zamknięte");
            return;
        }
        var handler = screen.getScreenHandler();
        if (swordSlot >= handler.slots.size() || buttonSlot >= handler.slots.size()) {
            stop(client, "Stop: inne okno");
            return;
        }
        ItemStack sword = handler.getSlot(swordSlot).getStack();
        String text = sword.isEmpty() ? "" : read(client, sword);

        if (text.isEmpty() || (waiting && text.equals(before))) {
            if (++waited > 100) stop(client, "Stop: miecz się nie zmienia lub zniknął");
            return;
        }
        if (waiting) {
            waiting = false;
            timer = 0;
        }
        waited = 0;
        // Odczekaj, aż serwer do końca zaktualizuje przedmiot
        if (++timer < delay) return;

        double best = best(text);
        if (best < 0) {
            stop(client, "Stop: nie widzę procentu w opisie miecza");
        } else if (best >= target) {
            stop(client, "TRAFIONE: " + best + "%");
            client.player.playSound(net.minecraft.sound.SoundEvents.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        } else if (clicks >= maxClicks) {
            stop(client, "Stop: limit " + maxClicks + " kliknięć");
        } else {
            before = text;
            waiting = true;
            clicks++;
            client.interactionManager.clickSlot(handler.syncId, buttonSlot, 1, SlotActionType.PICKUP, client.player);
        }
    }

    private String read(MinecraftClient client, ItemStack stack) {
        StringBuilder sb = new StringBuilder();
        for (Text line : stack.getTooltip(Item.TooltipContext.create(client.world), client.player, TooltipType.BASIC)) {
            sb.append(Formatting.strip(line.getString())).append('\n');
        }
        return sb.toString();
    }

    private double best(String text) {
        double best = -1;
        for (String line : text.split("\n")) {
            String low = line.toLowerCase();
            if (low.contains("szans")) continue;
            if (!keyword.isEmpty() && !low.contains(keyword)) continue;
            Matcher m = PERCENT.matcher(line);
            while (m.find()) best = Math.max(best, Double.parseDouble(m.group(1).replace(',', '.')));
        }
        return best;
    }

    private void load() {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("autoench.properties");
        try {
            if (!Files.exists(file)) {
                Files.writeString(file, "procent=49\nslowo=obraż\nopoznienie=10\nlimit=100\n", StandardCharsets.UTF_8);
            }
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(r);
            }
            target = Double.parseDouble(p.getProperty("procent", "49").trim());
            keyword = p.getProperty("slowo", "obraż").trim().toLowerCase();
            delay = Integer.parseInt(p.getProperty("opoznienie", "10").trim());
            maxClicks = Integer.parseInt(p.getProperty("limit", "100").trim());
        } catch (IOException | NumberFormatException e) {
            System.err.println("autoench: błąd configu " + e);
        }
    }

    private void stop(MinecraftClient client, String msg) {
        running = false;
        say(client, msg);
    }

    private void say(MinecraftClient client, String msg) {
        if (client.player != null) client.player.sendMessage(Text.literal("[AutoEnch] " + msg), false);
    }
}
