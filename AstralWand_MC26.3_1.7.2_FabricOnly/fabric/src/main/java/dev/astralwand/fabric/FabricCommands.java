package dev.astralwand.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import dev.astralwand.common.ScanManager;

public final class FabricCommands {
    private FabricCommands() { }

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
                dispatcher.register(Commands.literal("astralwand")
                        .then(Commands.literal("select")
                                .then(Commands.argument("slot", IntegerArgumentType.integer(1, 36))
                                        .executes(context -> ScanManager.selectForm(
                                                context.getSource().getPlayerOrException(),
                                                IntegerArgumentType.getInteger(context, "slot")))))
                        .then(Commands.literal("deactivate")
                                .executes(context -> ScanManager.deactivateSelectedForm(
                                        context.getSource().getPlayerOrException())))
                        .then(Commands.literal("menu")
                                .executes(context -> {
                                    ScanManager.openCreatureMenu(context.getSource().getPlayerOrException());
                                    return 1;
                                }))));
    }
}
