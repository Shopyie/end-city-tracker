package com.endtracker.client.command;

import com.endtracker.client.config.EndCityDataStore;
import com.endtracker.client.config.EndCityEntry;
import com.endtracker.client.detection.ClientEndCityDetector;
import com.endtracker.client.integration.XaeroIntegration;
import com.endtracker.client.prediction.EndCityPredictor;
import com.endtracker.client.render.EndTrackerHud;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.List;
import java.util.Objects;

/**
 * Clean, user-friendly client-side commands for EndTracker.
 *
 * <p>Exposes a single minimal command tree under {@code /et} (with {@code /endtracker} as full alias):
 * {@code start}, {@code stop}, {@code skip}, {@code ships}, {@code seed}, {@code list}, {@code hud}, {@code clear}.
 * Running {@code /et} opens an interactive clickable control panel right in chat.</p>
 */
public final class EndTrackerCommands {

    private EndTrackerCommands() {}

    public static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(buildCommand("et"));
        dispatcher.register(buildCommand("endtracker"));
    }

    private static LiteralArgumentBuilder<FabricClientCommandSource> buildCommand(String root) {
        return ClientCommands.literal(root)
                .executes(EndTrackerCommands::executeMenu)
                .then(ClientCommands.literal("help")
                        .executes(EndTrackerCommands::executeMenu))
                .then(ClientCommands.literal("start")
                        .executes(EndTrackerCommands::executeStart))
                .then(ClientCommands.literal("stop")
                        .executes(EndTrackerCommands::executeStop))
                .then(ClientCommands.literal("skip")
                        .executes(EndTrackerCommands::executeSkip))
                .then(ClientCommands.literal("ships")
                        .executes(EndTrackerCommands::executeToggleShips)
                        .then(ClientCommands.literal("on").executes(ctx -> executeSetShips(ctx, true)))
                        .then(ClientCommands.literal("off").executes(ctx -> executeSetShips(ctx, false))))
                .then(ClientCommands.literal("seed")
                        .executes(EndTrackerCommands::executeGetSeed)
                        .then(ClientCommands.argument("value", StringArgumentType.greedyString())
                                .executes(EndTrackerCommands::executeSetSeed)))
                .then(ClientCommands.literal("list")
                        .executes(EndTrackerCommands::executeList))
                .then(ClientCommands.literal("hud")
                        .executes(EndTrackerCommands::executeToggleHud)
                        .then(ClientCommands.literal("on").executes(ctx -> executeSetHud(ctx, true)))
                        .then(ClientCommands.literal("off").executes(ctx -> executeSetHud(ctx, false))))
                .then(ClientCommands.literal("clear")
                        .executes(EndTrackerCommands::executeClear));
    }

    private static MutableComponent actionButton(String labelKey, String hoverKey, String command) {
        return Component.literal(I18n.get(labelKey)).setStyle(
                Style.EMPTY
                        .withClickEvent(new ClickEvent.RunCommand(command))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal(I18n.get(hoverKey))))
        );
    }

    private static int executeMenu(CommandContext<FabricClientCommandSource> context) {
        Long seed = EndCityDataStore.getWorldSeed();
        boolean onlyShips = EndCityDataStore.isOnlyShips();
        boolean hudOn = EndCityDataStore.isHudEnabled();
        boolean active = EndCityDataStore.isContinuousSearch() || EndCityDataStore.hasTarget();

        String seedStatus = I18n.get(seed != null ? "endtracker.msg.status_seed_ok" : "endtracker.msg.status_seed_none");
        String filterStatus = I18n.get(onlyShips ? "endtracker.msg.status_ships_only" : "endtracker.msg.status_all_cities");
        String hudStatus = I18n.get(hudOn ? "endtracker.msg.status_on" : "endtracker.msg.status_off");

        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.menu_header")));
        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.menu_status", seedStatus, filterStatus, hudStatus)));

        MutableComponent buttons = Component.empty();
        if (active) {
            buttons.append(actionButton("endtracker.msg.btn_stop", "endtracker.msg.hover_stop", "/et stop"))
                   .append(Component.literal(" "))
                   .append(actionButton("endtracker.msg.btn_skip", "endtracker.msg.hover_skip", "/et skip"));
        } else {
            buttons.append(actionButton("endtracker.msg.btn_start", "endtracker.msg.hover_start", "/et start"));
        }
        buttons.append(Component.literal(" "))
               .append(actionButton("endtracker.msg.btn_ships", "endtracker.msg.hover_ships", "/et ships"))
               .append(Component.literal(" "))
               .append(actionButton("endtracker.msg.btn_hud", "endtracker.msg.hover_hud", "/et hud"))
               .append(Component.literal(" "))
               .append(actionButton("endtracker.msg.btn_list", "endtracker.msg.hover_list", "/et list"));

        context.getSource().sendFeedback(buttons);
        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.menu_commands")));
        return 1;
    }

    private static int executeStart(CommandContext<FabricClientCommandSource> context) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return 0;

        if (!EndCityDataStore.isHudEnabled()) {
            EndCityDataStore.setHudEnabled(true);
        }

        Long seed = EndCityDataStore.getWorldSeed();
        if (seed == null) {
            // Smart fallback when server seed is unknown: navigate to nearest unvisited discovered city if available
            EndCityEntry nearest = EndCityDataStore.findNearestUnvisited(player.getX(), player.getY(), player.getZ());
            if (nearest != null) {
                int dist = (int) Math.round(nearest.distanceHorizontalTo(player.getX(), player.getZ()));
                EndCityDataStore.setTarget(nearest.x(), nearest.y(), nearest.z(), nearest.hasShip());
                String label = I18n.get(nearest.hasShip() ? "endtracker.label.ship" : "endtracker.label.city");
                context.getSource().sendFeedback(Component.literal(I18n.get(
                        "endtracker.msg.start_saved_target",
                        label, nearest.x(), nearest.y(), nearest.z(), dist
                )));
                return 1;
            }

            context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.start_no_seed")));
            return 0;
        }

        EndCityDataStore.setContinuousSearch(true);

        double px = player.getX();
        double pz = player.getZ();
        String worldKeySnapshot = EndCityDataStore.getCurrentWorldKey();
        boolean onlyShipsSnapshot = EndCityDataStore.isOnlyShips();
        List<EndCityEntry> existing = EndCityDataStore.getEntries();
        List<long[]> reached = EndCityDataStore.getReachedCandidatesSnapshot();

        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.start_searching")));

        EndCityPredictor.findNearbyPredictionsAsync(seed, px, pz, 15, 3, existing, onlyShipsSnapshot, reached)
                .thenAccept(predictions -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null) {
                        mc.execute(() -> {
                            LocalPlayer curPlayer = mc.player;
                            if (curPlayer == null
                                    || !EndCityDataStore.isContinuousSearch()
                                    || !Objects.equals(worldKeySnapshot, EndCityDataStore.getCurrentWorldKey())) {
                                return;
                            }

                            if (predictions.isEmpty()) {
                                curPlayer.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.none_nearby")));
                                return;
                            }

                            XaeroIntegration.removeEstimatedWaypoints();
                            for (EndCityPredictor.PredictedCity p : predictions) {
                                String wpName = p.hasShip() ? "End Ship (Est)" : "End City (Est)";
                                XaeroIntegration.addWaypoint(wpName, p.blockX(), p.blockY(), p.blockZ(), true, p.hasShip());
                            }

                            EndCityPredictor.PredictedCity closest = predictions.get(0);
                            EndCityDataStore.setTarget(closest.blockX(), closest.blockY(), closest.blockZ(), closest.hasShip());

                            String label = I18n.get(closest.hasShip() ? "endtracker.label.ship" : "endtracker.label.city");
                            String xaeroTag = XaeroIntegration.isXaeroAvailable() ? I18n.get("endtracker.label.xaero_active") : "";
                            curPlayer.sendSystemMessage(Component.literal(I18n.get(
                                    "endtracker.msg.start_target_set",
                                    label, closest.blockX(), closest.blockY(), closest.blockZ(),
                                    Math.round(closest.distanceToPlayer()), xaeroTag
                            )));
                            curPlayer.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.start_auto_hint")));
                        });
                    }
                });

        return 1;
    }

    private static int executeStop(CommandContext<FabricClientCommandSource> context) {
        EndCityDataStore.setContinuousSearch(false);
        EndCityDataStore.clearTarget();
        XaeroIntegration.removeEstimatedWaypoints();

        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.stopped")));
        return 1;
    }

    private static int executeSkip(CommandContext<FabricClientCommandSource> context) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return 0;

        if (!EndCityDataStore.hasTarget()) {
            context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.skip_no_target")));
            return 0;
        }

        int tx = EndCityDataStore.getTargetX();
        int tz = EndCityDataStore.getTargetZ();

        // Exclude this candidate from prediction & mark any matching saved city visited
        EndCityDataStore.markCandidateReached(tx, tz);
        for (EndCityEntry entry : EndCityDataStore.getEntries()) {
            if (!entry.visited() && entry.distanceHorizontalTo(tx, tz) < EndCityDataStore.DEDUP_RADIUS) {
                EndCityDataStore.markVisited(entry.id());
            }
        }
        XaeroIntegration.removeNearbyEstimatedWaypoint(tx, tz, 140.0);
        EndCityDataStore.clearTarget();

        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.skipped")));

        Long seed = EndCityDataStore.getWorldSeed();
        if (seed != null) {
            EndCityDataStore.setContinuousSearch(true);
            ClientEndCityDetector.triggerContinuousSearchNow(player);
        } else {
            EndCityEntry nextSaved = EndCityDataStore.findNearestUnvisited(player.getX(), player.getY(), player.getZ());
            if (nextSaved != null) {
                int dist = (int) Math.round(nextSaved.distanceHorizontalTo(player.getX(), player.getZ()));
                EndCityDataStore.setTarget(nextSaved.x(), nextSaved.y(), nextSaved.z(), nextSaved.hasShip());
                String label = I18n.get(nextSaved.hasShip() ? "endtracker.label.ship" : "endtracker.label.city");
                context.getSource().sendFeedback(Component.literal(I18n.get(
                        "endtracker.msg.start_saved_target",
                        label, nextSaved.x(), nextSaved.y(), nextSaved.z(), dist
                )));
            } else {
                context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.none_nearby")));
            }
        }

        return 1;
    }

    private static int executeToggleShips(CommandContext<FabricClientCommandSource> context) {
        return executeSetShips(context, !EndCityDataStore.isOnlyShips());
    }

    private static int executeSetShips(CommandContext<FabricClientCommandSource> context, boolean enable) {
        EndCityDataStore.setOnlyShips(enable);
        context.getSource().sendFeedback(Component.literal(I18n.get(
                enable ? "endtracker.msg.ships_on" : "endtracker.msg.ships_off"
        )));

        if (enable && EndCityDataStore.hasTarget() && !EndCityDataStore.isTargetShip()) {
            EndCityDataStore.clearTarget();
            if (EndCityDataStore.isContinuousSearch()) {
                ClientEndCityDetector.triggerContinuousSearchNow(Minecraft.getInstance().player);
            }
        }
        return 1;
    }

    private static int executeGetSeed(CommandContext<FabricClientCommandSource> context) {
        Long seed = EndCityDataStore.getWorldSeed();
        if (seed == null) {
            context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.seed_none")));
        } else {
            context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.seed_current", seed)));
        }
        return 1;
    }

    private static int executeSetSeed(CommandContext<FabricClientCommandSource> context) {
        String input = StringArgumentType.getString(context, "value").trim();
        long parsedSeed;
        try {
            parsedSeed = Long.parseLong(input);
        } catch (NumberFormatException e) {
            parsedSeed = input.hashCode();
        }

        EndCityDataStore.setWorldSeed(parsedSeed);
        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.seed_set", parsedSeed)));
        return 1;
    }

    private static int executeList(CommandContext<FabricClientCommandSource> context) {
        List<EndCityEntry> entries = EndCityDataStore.getEntries();

        if (entries.isEmpty()) {
            context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.list_empty")));
            return 1;
        }

        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.list_header")));
        for (int i = 0; i < entries.size(); i++) {
            context.getSource().sendFeedback(Component.literal("§7#" + (i + 1) + " " + entries.get(i).toDisplayString()));
        }

        long unvisited = entries.stream().filter(e -> !e.visited()).count();
        MutableComponent footer = Component.literal(I18n.get("endtracker.msg.list_total", entries.size(), unvisited))
                .append(actionButton("endtracker.msg.btn_clear", "endtracker.msg.hover_clear", "/et clear"));
        context.getSource().sendFeedback(footer);
        return 1;
    }

    private static int executeToggleHud(CommandContext<FabricClientCommandSource> context) {
        EndTrackerHud.toggleHud();
        return 1;
    }

    private static int executeSetHud(CommandContext<FabricClientCommandSource> context, boolean enable) {
        EndTrackerHud.setHudEnabled(enable);
        return 1;
    }

    private static int executeClear(CommandContext<FabricClientCommandSource> context) {
        int count = EndCityDataStore.getEntries().size();
        EndCityDataStore.clearAll();
        XaeroIntegration.removeEstimatedWaypoints();

        context.getSource().sendFeedback(Component.literal(I18n.get("endtracker.msg.cleared", count)));
        return 1;
    }
}
