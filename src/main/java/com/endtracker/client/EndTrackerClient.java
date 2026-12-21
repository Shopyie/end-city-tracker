package com.endtracker.client;

import com.endtracker.client.command.EndTrackerCommands;
import com.endtracker.client.config.EndCityDataStore;
import com.endtracker.client.detection.ClientEndCityDetector;
import com.endtracker.client.render.EndTrackerHud;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterHudLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.VanillaHudLayers;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Main entry point for the EndTracker client-side NeoForge mod in Minecraft 26.4.
 */
@Mod(value = EndTrackerClient.MOD_ID, dist = Dist.CLIENT)
public class EndTrackerClient {

    public static final String MOD_ID = "endtracker";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static KeyMapping TOGGLE_HUD_KEY;
    public static KeyMapping MARK_LOOTED_KEY;

    private static ClientLevel lastLevel = null;
    private static int worldCheckCounter = 0;

    public EndTrackerClient(IEventBus modEventBus) {
        LOGGER.info("[EndTracker] Initializing client-side End City Tracker (NeoForge) for Minecraft 26.4...");

        // 1. Load persisted local JSON
        EndCityDataStore.load();

        // 2. Register Mod Bus client setup events (key mappings & HUD layer)
        modEventBus.addListener(EndTrackerClient::onRegisterKeyMappings);
        modEventBus.addListener(EndTrackerClient::onRegisterGuiLayers);

        // 3. Register Game Bus client events (commands & client tick)
        NeoForge.EVENT_BUS.addListener(EndTrackerClient::onRegisterClientCommands);
        NeoForge.EVENT_BUS.addListener(EndTrackerClient::onClientTick);

        LOGGER.info("[EndTracker] Client initialization complete.");
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        TOGGLE_HUD_KEY = new KeyMapping(
                "key.endtracker.toggle_hud",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_H,
                KeyMapping.Category.MISC
        );
        MARK_LOOTED_KEY = new KeyMapping(
                "key.endtracker.mark_looted",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_K,
                KeyMapping.Category.MISC
        );
        event.register(TOGGLE_HUD_KEY);
        event.register(MARK_LOOTED_KEY);
    }

    private static void onRegisterGuiLayers(RegisterHudLayersEvent event) {
        EndTrackerHud hud = new EndTrackerHud();
        event.registerAbove(
                VanillaHudLayers.CHAT,
                Identifier.fromNamespaceAndPath(MOD_ID, "hud"),
                hud::extractRenderState
        );
    }

    private static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        EndTrackerCommands.register(event.getDispatcher());
        LOGGER.info("[EndTracker] Client commands registered.");
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        if (client.level != lastLevel || ++worldCheckCounter >= 40) {
            lastLevel = client.level;
            worldCheckCounter = 0;
            EndCityDataStore.checkWorldChange();
        }

        if (TOGGLE_HUD_KEY != null) {
            while (TOGGLE_HUD_KEY.consumeClick()) {
                EndTrackerHud.toggleHud();
            }
        }

        if (MARK_LOOTED_KEY != null) {
            while (MARK_LOOTED_KEY.consumeClick()) {
                if (client.player != null) {
                    ClientEndCityDetector.confirmManualLoot(client.player);
                }
            }
        }

        ClientEndCityDetector.onClientTick(client);
    }

    public static String getEnglishKeyLabel(KeyMapping mapping, String fallback) {
        if (mapping == null) return fallback;
        try {
            return formatKeySaveString(mapping.saveString(), fallback);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public static String formatKeySaveString(String saveStr, String fallback) {
        if (saveStr == null || saveStr.isBlank()) return fallback;
        if ("key.keyboard.unknown".equals(saveStr)) return "-";
        if (saveStr.startsWith("key.keyboard.")) {
            String raw = saveStr.substring("key.keyboard.".length());
            return switch (raw) {
                case "space" -> "Space";
                case "left.shift" -> "LShift";
                case "right.shift" -> "RShift";
                case "left.control" -> "LCtrl";
                case "right.control" -> "RCtrl";
                case "left.alt" -> "LAlt";
                case "right.alt" -> "RAlt";
                case "tab" -> "Tab";
                case "enter" -> "Enter";
                case "backspace" -> "Backspace";
                case "caps.lock" -> "Caps";
                case "escape" -> "Esc";
                case "grave.accent" -> "`";
                case "minus" -> "-";
                case "equal" -> "=";
                case "left.bracket" -> "[";
                case "right.bracket" -> "]";
                case "backslash" -> "\\";
                case "semicolon" -> ";";
                case "apostrophe" -> "'";
                case "comma" -> ",";
                case "period" -> ".";
                case "slash" -> "/";
                default -> {
                    if (raw.startsWith("keypad.")) {
                        yield "Num " + raw.substring("keypad.".length()).toUpperCase(java.util.Locale.ROOT);
                    }
                    if (raw.length() == 1 || (raw.startsWith("f") && raw.length() <= 3)) {
                        yield raw.toUpperCase(java.util.Locale.ROOT);
                    }
                    yield Character.toUpperCase(raw.charAt(0)) + raw.substring(1).replace('.', ' ');
                }
            };
        }
        if (saveStr.startsWith("key.mouse.")) {
            String raw = saveStr.substring("key.mouse.".length());
            return switch (raw) {
                case "left" -> "LMB";
                case "right" -> "RMB";
                case "middle" -> "MMB";
                default -> "Mouse " + raw;
            };
        }
        return fallback;
    }
}
