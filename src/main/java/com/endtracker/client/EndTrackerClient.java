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
 * Main entry point for the EndTracker client-side mod in Minecraft 26.3.
 */
public class EndTrackerClient implements ClientModInitializer {

    public static final String MOD_ID = "endtracker";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final KeyMapping TOGGLE_HUD_KEY = KeyMappingHelper.registerKeyMapping(
            new KeyMapping(
                    "key.endtracker.toggle_hud",
                    InputConstants.Type.KEYBOARD,
                    InputConstants.KEY_H,
                    KeyMapping.Category.MISC
            )
    );

    private static ClientLevel lastLevel = null;
    private static int worldCheckCounter = 0;

    @Override
    public void onInitializeClient() {
        LOGGER.info("[EndTracker] Initializing client-side End City Tracker for Minecraft 26.3...");

        // 1. Load persisted local JSON
        EndCityDataStore.load();

        // 2. Register client-side commands
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            EndTrackerCommands.register(dispatcher);
            LOGGER.info("[EndTracker] Client commands registered.");
        });

        // 3. Register HUD element after CHAT (HudMixin wraps CHAT unconditionally every frame)
        HudElementRegistry.attachElementAfter(
                VanillaHudElements.CHAT,
                Identifier.fromNamespaceAndPath(MOD_ID, "hud"),
                new EndTrackerHud()
        );

        // 4. Register client tick callback for world sync, keybinds, and detection
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // Immediately synchronize per-world data on join, disconnect, or dimension change
            if (client.level != lastLevel || ++worldCheckCounter >= 40) {
                lastLevel = client.level;
                worldCheckCounter = 0;
                EndCityDataStore.checkWorldChange();
                // Sync singleplayer seed promptly so standby HUD displays accurate seed status
                if (client.level != null && client.hasSingleplayerServer()) {
                    EndCityDataStore.getWorldSeed();
                }
            }

            while (TOGGLE_HUD_KEY.consumeClick()) {
                EndTrackerHud.toggleHud();
            }

            ClientEndCityDetector.onClientTick(client);
        });

        LOGGER.info("[EndTracker] Client initialization complete.");
    }
}
