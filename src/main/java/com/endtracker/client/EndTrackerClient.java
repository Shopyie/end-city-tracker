package com.endtracker.client;

import com.endtracker.client.command.EndTrackerCommands;
import com.endtracker.client.config.EndCityDataStore;
import com.endtracker.client.detection.ClientEndCityDetector;
import com.endtracker.client.render.EndTrackerHud;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Main entry point for the EndTracker client-side mod in Minecraft 26.4.
 */
public class EndTrackerClient implements ClientModInitializer {

    public static final String MOD_ID = "endtracker";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static KeyMapping TOGGLE_HUD_KEY;
    public static KeyMapping MARK_LOOTED_KEY;

    private static ClientLevel lastLevel = null;
    private static int worldCheckCounter = 0;

    @Override
    public void onInitializeClient() {
        LOGGER.info("[EndTracker] Initializing client-side End City Tracker for Minecraft 26.4...");

        TOGGLE_HUD_KEY = KeyMappingHelper.registerKeyMapping(
                new KeyMapping(
                        "key.endtracker.toggle_hud",
                        InputConstants.Type.KEYBOARD,
                        InputConstants.KEY_H,
                        KeyMapping.Category.MISC
                )
        );
        MARK_LOOTED_KEY = KeyMappingHelper.registerKeyMapping(
                new KeyMapping(
                        "key.endtracker.mark_looted",
                        InputConstants.Type.KEYBOARD,
                        InputConstants.KEY_K,
                        KeyMapping.Category.MISC
                )
        );

        // 1. Load persisted local JSON
        EndCityDataStore.load();

        // 2. Register client-side commands
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            EndTrackerCommands.register(dispatcher);
            LOGGER.info("[EndTracker] Client commands registered.");
        });

        // 3. Register HUD element after CHAT
        HudElementRegistry.attachElementAfter(
                VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(MOD_ID, "hud"),
                new EndTrackerHud()
        );

        // 4. Register client tick callback for world sync, keybinds, and detection
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level != lastLevel || ++worldCheckCounter >= 40) {
                lastLevel = client.level;
                worldCheckCounter = 0;
                EndCityDataStore.checkWorldChange();
            }

            while (TOGGLE_HUD_KEY.consumeClick()) {
                EndTrackerHud.toggleHud();
            }

            while (MARK_LOOTED_KEY.consumeClick()) {
                if (client.player != null) {
                    ClientEndCityDetector.confirmManualLoot(client.player);
                }
            }

            ClientEndCityDetector.onClientTick(client);
        });

        LOGGER.info("[EndTracker] Client initialization complete.");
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
