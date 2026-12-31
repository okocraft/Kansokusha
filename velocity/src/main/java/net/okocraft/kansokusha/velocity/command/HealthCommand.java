package net.okocraft.kansokusha.velocity.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandSource;
import net.okocraft.kansokusha.common.command.HealthCommandSupport;
import net.okocraft.kansokusha.common.search.EventSearchBackend;
import org.jetbrains.annotations.NotNullByDefault;

@NotNullByDefault
final class HealthCommand {

    static LiteralCommandNode<CommandSource> createHealthCommand(EventSearchBackend backend) {
        return BrigadierCommand.literalArgumentBuilder("health")
            .requires(source -> source.hasPermission(HealthCommandSupport.PERMISSION))
            .executes(context -> {
                HealthCommandSupport.execute(backend, context.getSource()::sendMessage);
                return Command.SINGLE_SUCCESS;
            })
            .then(BrigadierCommand.literalArgumentBuilder("stored")
                .executes(context -> {
                    HealthCommandSupport.executeStored(backend, context.getSource()::sendMessage);
                    return Command.SINGLE_SUCCESS;
                }))
            .then(BrigadierCommand.literalArgumentBuilder("daily")
                .executes(context -> {
                    HealthCommandSupport.executeDaily(backend, null, context.getSource()::sendMessage);
                    return Command.SINGLE_SUCCESS;
                })
                .then(BrigadierCommand.requiredArgumentBuilder("event-type", StringArgumentType.greedyString())
                    .executes(context -> {
                        HealthCommandSupport.executeDaily(
                            backend,
                            StringArgumentType.getString(context, "event-type"),
                            context.getSource()::sendMessage
                        );
                        return Command.SINGLE_SUCCESS;
                    })))
            .build();
    }

    private HealthCommand() {
        throw new UnsupportedOperationException();
    }
}
