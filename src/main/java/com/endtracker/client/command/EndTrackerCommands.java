package com.endtracker.client.command;

import com.endtracker.client.EndTrackerClient;
import com.endtracker.client.config.EndCityDataStore;
import com.endtracker.client.config.EndCityEntry;
import com.endtracker.client.detection.ClientEndCityDetector;
import com.endtracker.client.integration.XaeroIntegration;
import com.endtracker.client.render.EndTrackerHud;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.List;

/**
 * Clean, user-friendly client-side commands for EndTracker.
 *
 * <p>Exposes {@code /et} (and {@code /endtracker}):
 * {@code start}, {@code stop}, {@code skip}, {@code done}, {@code route}, {@code ships},
 * {@code seed}, {@code list}, {@code hud}, {@code clear}, {@code help}.</p>
 */
public final class EndTrackerCommands {

    private EndTrackerCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(buildCommand("et"));
        dispatcher.register(buildCommand("endtracker"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildCommand(String root) {
        return Commands.literal(root)
                .executes(EndTrackerCommands::executeMenu)
                .then(Commands.literal("help")
                        .executes(EndTrackerCommands::executeMenu))
                .then(Commands.literal("start")
                        .executes(EndTrackerCommands::executeStart))
                .then(Commands.literal("stop")
                        .executes(EndTrackerCommands::executeStop))
                .then(Commands.literal("skip")
                        .executes(EndTrackerCommands::executeSkip))
                .then(Commands.literal("done")
                        .executes(EndTrackerCommands::executeDone))
                .then(Commands.literal("route")
                        .executes(EndTrackerCommands::executeToggleRoute)
                        .then(Commands.literal("on").executes(ctx -> executeSetRoute(ctx, true)))
                        .then(Commands.literal("off").executes(ctx -> executeSetRoute(ctx, false)))
                        .then(Commands.literal("radar").executes(EndTrackerCommands::executeToggleRadar))
                        .then(Commands.literal("clear").executes(EndTrackerCommands::executeClearRoute)))
                .then(Commands.literal("ships")
                        .executes(EndTrackerCommands::executeToggleShips)
                        .then(Commands.literal("on").executes(ctx -> executeSetShips(ctx, true)))
                        .then(Commands.literal("off").executes(ctx -> executeSetShips(ctx, false))))
                .then(Commands.literal("seed")
                        .executes(EndTrackerCommands::executeSeedCommand)
                        .then(Commands.literal("on")
                                .executes(EndTrackerCommands::executeSeedCommand))
                        .then(Commands.literal("off")
                                .executes(EndTrackerCommands::executeDisableSeed))
                        .then(Commands.literal("clear")
                                .executes(EndTrackerCommands::executeDisableSeed))
                        .then(Commands.argument("value", StringArgumentType.greedyString())
                                .executes(EndTrackerCommands::executeSetSeed)))
                .then(Commands.literal("list")
                        .executes(EndTrackerCommands::executeList))
                .then(Commands.literal("hud")
                        .executes(EndTrackerCommands::executeToggleHud)
                        .then(Commands.literal("on").executes(ctx -> executeSetHud(ctx, true)))
                        .then(Commands.literal("off").executes(ctx -> executeSetHud(ctx, false))))
                .then(Commands.literal("clear")
                        .executes(EndTrackerCommands::executeClear));
    }

    private static MutableComponent actionButton(String labelKey, String hoverKey, String command) {
        return Component.literal(I18n.get(labelKey)).setStyle(
                Style.EMPTY
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(I18n.get(hoverKey))))
        );
    }

    private static int executeMenu(CommandContext<CommandSourceStack> context) {
        Long seed = EndCityDataStore.getWorldSeed();
        boolean onlyShips = EndCityDataStore.isOnlyShips();
        boolean hudOn = EndCityDataStore.isHudEnabled();
        boolean active = EndCityDataStore.isContinuousSearch()
                || EndCityDataStore.isSeedlessRouting()
                || EndCityDataStore.hasTarget();

        String seedStatus = I18n.get(seed != null ? "endtracker.msg.status_seed_ok" : "endtracker.msg.status_seed_none");
        String filterStatus = I18n.get(onlyShips ? "endtracker.msg.status_ships_only" : "endtracker.msg.status_all_cities");
        String hudStatus = I18n.get(hudOn ? "endtracker.msg.status_on" : "endtracker.msg.status_off");

        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.menu_header")));

        MutableComponent statusMsg = Component.literal(I18n.get("endtracker.msg.menu_status", seedStatus, filterStatus, hudStatus));
        Minecraft mc = Minecraft.getInstance();
        if (seed != null) {
            statusMsg.append(Component.literal(" "))
                     .append(actionButton("endtracker.msg.btn_seed_off", "endtracker.msg.hover_seed_off", "/et seed off"));
        } else if (mc != null && mc.hasSingleplayerServer()) {
            statusMsg.append(Component.literal(" "))
                     .append(actionButton("endtracker.msg.btn_seed_on", "endtracker.msg.hover_seed_on", "/et seed"));
        }
        context.getSource().sendSystemMessage(statusMsg);

        MutableComponent buttons = Component.empty();
        if (active) {
            buttons.append(actionButton("endtracker.msg.btn_stop", "endtracker.msg.hover_stop", "/et stop"))
                   .append(Component.literal(" "))
                   .append(actionButton("endtracker.msg.btn_done", "endtracker.msg.hover_done", "/et done"))
                   .append(Component.literal(" "))
                   .append(actionButton("endtracker.msg.btn_skip", "endtracker.msg.hover_skip", "/et skip"));
        } else {
            buttons.append(actionButton("endtracker.msg.btn_start", "endtracker.msg.hover_start", "/et start"))
                   .append(Component.literal(" "))
                   .append(actionButton("endtracker.msg.btn_route", "endtracker.msg.hover_route", "/et route"));
        }
        buttons.append(Component.literal(" "))
               .append(actionButton("endtracker.msg.btn_ships", "endtracker.msg.hover_ships", "/et ships"))
               .append(Component.literal(" "))
               .append(actionButton("endtracker.msg.btn_hud", "endtracker.msg.hover_hud", "/et hud"))
               .append(Component.literal(" "))
               .append(actionButton("endtracker.msg.btn_list", "endtracker.msg.hover_list", "/et list"));

        context.getSource().sendSystemMessage(buttons);
        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.menu_commands")));
        return 1;
    }

    private static int executeStart(CommandContext<CommandSourceStack> context) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return 0;

        if (!EndCityDataStore.isHudEnabled()) {
            EndCityDataStore.setHudEnabled(true);
        }

        Long seed = EndCityDataStore.getWorldSeed();
        if (seed == null) {
            return startSeedlessRouting(context.getSource(), player);
        }

        EndCityDataStore.setSeedlessRouting(false);
        XaeroIntegration.removeRouteWaypoints();
        EndCityDataStore.setContinuousSearch(true);

        EndCityDataStore.clearTarget();
        XaeroIntegration.removeEstimatedWaypoints();
        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.start_searching")));
        ClientEndCityDetector.startPrediction(player);
        return 1;
    }

    private static int startSeedlessRouting(CommandSourceStack source, LocalPlayer player) {
        if (!EndCityDataStore.isHudEnabled()) {
            EndCityDataStore.setHudEnabled(true);
        }
        EndCityDataStore.setContinuousSearch(false);
        XaeroIntegration.removeEstimatedWaypoints();
        EndCityDataStore.setSeedlessRouting(true);

        if (source != null) {
            source.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.route_started")));
        } else {
            player.sendSystemMessage(Component.literal(I18n.get("endtracker.msg.route_started")));
        }

        ClientEndCityDetector.triggerSeedlessRoutingNow(player);
        return 1;
    }

    private static int executeStop(CommandContext<CommandSourceStack> context) {
        EndCityDataStore.setContinuousSearch(false);
        EndCityDataStore.setSeedlessRouting(false);
        EndCityDataStore.clearTarget();
        EndCityDataStore.resetSearchHistory();
        XaeroIntegration.removeEstimatedWaypoints();
        XaeroIntegration.removeRouteWaypoints();

        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.stopped")));
        return 1;
    }

    private static int executeSkip(CommandContext<CommandSourceStack> context) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return 0;

        if (!EndCityDataStore.hasTarget()) {
            context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.skip_no_target")));
            return 0;
        }

        int tx = EndCityDataStore.getTargetX();
        int tz = EndCityDataStore.getTargetZ();

        if (EndCityDataStore.isTargetRoute()) {
            EndCityDataStore.markRouteNodeSkipped(tx, tz);
            XaeroIntegration.removeRouteWaypoints();
            EndCityDataStore.clearTarget();
            context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.skipped")));
            EndCityDataStore.setSeedlessRouting(true);
            ClientEndCityDetector.triggerSeedlessRoutingNow(player);
            return 1;
        }

        EndCityDataStore.skipCity(tx, tz, EndCityDataStore.getTargetEntryId());
        XaeroIntegration.removeNearbyEstimatedWaypoint(tx, tz, 140.0);
        EndCityDataStore.clearTarget();

        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.skipped")));

        if (EndCityDataStore.isSeedlessRouting()) {
            ClientEndCityDetector.triggerSeedlessRoutingNow(player);
            return 1;
        }

        Long seed = EndCityDataStore.getWorldSeed();
        if (seed != null) {
            EndCityDataStore.setContinuousSearch(true);
            ClientEndCityDetector.triggerContinuousSearchNow(player);
        } else {
            EndCityEntry nextSaved = EndCityDataStore.findNearestUnvisited(player.getX(), player.getY(), player.getZ());
            if (nextSaved != null) {
                int dist = (int) Math.round(nextSaved.distanceHorizontalTo(player.getX(), player.getZ()));
                EndCityDataStore.setEntryTarget(nextSaved);
                String label = I18n.get(nextSaved.hasShip() ? "endtracker.label.ship" : "endtracker.label.city");
                context.getSource().sendSystemMessage(Component.literal(I18n.get(
                        "endtracker.msg.start_saved_target",
                        label, nextSaved.x(), nextSaved.y(), nextSaved.z(), dist
                )));
            } else {
                context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.none_nearby")));
            }
        }

        return 1;
    }

    private static int executeDone(CommandContext<CommandSourceStack> context) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return 0;
        return ClientEndCityDetector.confirmManualLoot(player) ? 1 : 0;
    }

    private static int executeToggleRoute(CommandContext<CommandSourceStack> context) {
        return executeSetRoute(context, !EndCityDataStore.isSeedlessRouting());
    }

    private static int executeSetRoute(CommandContext<CommandSourceStack> context, boolean enable) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return 0;

        if (enable) {
            return startSeedlessRouting(context.getSource(), player);
        }

        EndCityDataStore.setSeedlessRouting(false);
        if (EndCityDataStore.isTargetRoute()) {
            EndCityDataStore.clearTarget();
        }
        XaeroIntegration.removeRouteWaypoints();
        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.route_stopped")));
        return 1;
    }

    private static int executeToggleRadar(CommandContext<CommandSourceStack> context) {
        EndCityDataStore.RadarMode next = EndCityDataStore.toggleRadarMode();
        String modeNameKey = switch (next) {
            case AUTO -> "endtracker.msg.radar_mode_auto";
            case ON -> "endtracker.msg.radar_mode_on";
            case OFF -> "endtracker.msg.radar_mode_off";
        };
        context.getSource().sendSystemMessage(Component.literal(I18n.get(
                "endtracker.msg.radar_mode", I18n.get(modeNameKey)
        )));
        return 1;
    }

    private static int executeClearRoute(CommandContext<CommandSourceStack> context) {
        EndCityDataStore.clearExploredCells();
        XaeroIntegration.removeRouteWaypoints();
        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.route_cleared")));
        return 1;
    }

    private static int executeToggleShips(CommandContext<CommandSourceStack> context) {
        return executeSetShips(context, !EndCityDataStore.isOnlyShips());
    }

    private static int executeSetShips(CommandContext<CommandSourceStack> context, boolean enable) {
        if (enable != EndCityDataStore.isOnlyShips()) XaeroIntegration.removeEstimatedWaypoints();
        EndCityDataStore.setOnlyShips(enable);
        context.getSource().sendSystemMessage(Component.literal(I18n.get(
                enable ? "endtracker.msg.ships_on" : "endtracker.msg.ships_off"
        )));

        if (enable && EndCityDataStore.hasTarget() && !EndCityDataStore.isTargetRoute() && !EndCityDataStore.isTargetShip()) {
            EndCityDataStore.clearTarget();
            LocalPlayer player = Minecraft.getInstance().player;
            if (EndCityDataStore.isContinuousSearch()) {
                ClientEndCityDetector.triggerContinuousSearchNow(player);
            } else if (EndCityDataStore.isSeedlessRouting()) {
                ClientEndCityDetector.triggerSeedlessRoutingNow(player);
            }
        }
        return 1;
    }

    private static int executeSeedCommand(CommandContext<CommandSourceStack> context) {
        Minecraft mc = Minecraft.getInstance();
        boolean isSp = mc != null && mc.hasSingleplayerServer();
        Long current = EndCityDataStore.getWorldSeed();
        if (current == null) {
            if (isSp) {
                Long synced = EndCityDataStore.syncSingleplayerSeed();
                if (synced != null) {
                    MutableComponent msg = Component.literal(I18n.get("endtracker.msg.seed_loaded_sp", synced))
                            .append(Component.literal(" "))
                            .append(actionButton("endtracker.msg.btn_seed_off", "endtracker.msg.hover_seed_off", "/et seed off"));
                    context.getSource().sendSystemMessage(msg);
                    return 1;
                }
            }
            context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.seed_none")));
            return 1;
        }

        MutableComponent msg = Component.literal(I18n.get("endtracker.msg.seed_current", current))
                .append(Component.literal(" "))
                .append(actionButton("endtracker.msg.btn_seed_off", "endtracker.msg.hover_seed_off", "/et seed off"));
        context.getSource().sendSystemMessage(msg);
        return 1;
    }

    private static int executeDisableSeed(CommandContext<CommandSourceStack> context) {
        EndCityDataStore.clearWorldSeed();
        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.seed_disabled")));
        return 1;
    }

    private static int executeSetSeed(CommandContext<CommandSourceStack> context) {
        String input = StringArgumentType.getString(context, "value").trim();
        if (input.equalsIgnoreCase("off") || input.equalsIgnoreCase("clear") || input.equalsIgnoreCase("disable")) {
            return executeDisableSeed(context);
        }
        if (input.equalsIgnoreCase("on") || input.equalsIgnoreCase("auto")) {
            return executeSeedCommand(context);
        }

        long parsedSeed;
        try {
            parsedSeed = Long.parseLong(input);
        } catch (NumberFormatException e) {
            parsedSeed = input.hashCode();
        }

        EndCityDataStore.setWorldSeed(parsedSeed);
        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.seed_set", parsedSeed)));
        return 1;
    }

    private static int executeList(CommandContext<CommandSourceStack> context) {
        List<EndCityEntry> entries = EndCityDataStore.getEntries();

        if (entries.isEmpty()) {
            context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.list_empty")));
            return 1;
        }

        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.list_header")));
        for (int i = 0; i < entries.size(); i++) {
            context.getSource().sendSystemMessage(Component.literal("§7#" + (i + 1) + " " + entries.get(i).toDisplayString()));
        }

        long unvisited = entries.stream().filter(e -> !e.visited()).count();
        MutableComponent footer = Component.literal(I18n.get("endtracker.msg.list_total", entries.size(), unvisited))
                .append(actionButton("endtracker.msg.btn_clear", "endtracker.msg.hover_clear", "/et clear"));
        context.getSource().sendSystemMessage(footer);
        return 1;
    }

    private static int executeToggleHud(CommandContext<CommandSourceStack> context) {
        EndTrackerHud.toggleHud();
        return 1;
    }

    private static int executeSetHud(CommandContext<CommandSourceStack> context, boolean enable) {
        EndTrackerHud.setHudEnabled(enable);
        return 1;
    }

    private static int executeClear(CommandContext<CommandSourceStack> context) {
        int count = EndCityDataStore.getEntries().size();
        EndCityDataStore.clearAll();
        XaeroIntegration.removeEstimatedWaypoints();
        XaeroIntegration.removeRouteWaypoints();

        context.getSource().sendSystemMessage(Component.literal(I18n.get("endtracker.msg.cleared", count)));
        return 1;
    }
}
