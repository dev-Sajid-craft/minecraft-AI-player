package dev.sajid.aiplayer;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.stream.Collectors;

public final class AiCommands {
    private AiCommands() {}

    private static RequiredArgumentBuilder<CommandSourceStack, String> name() {
        return Commands.argument("name", StringArgumentType.word()).suggests((ctx, builder) -> {
            AiManager m = AiPlayerMod.manager();
            if (m != null) m.all().forEach(b -> builder.suggest(b.memory.name));
            return builder.buildFuture();
        });
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("ai")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("spawn").then(name().executes(ctx -> {
                    CommandSourceStack src = ctx.getSource();
                    String n = StringArgumentType.getString(ctx, "name");
                    String error = AiPlayerMod.manager().spawn(n, src.getLevel(), BlockPos.containing(src.getPosition()));
                    return error == null ? ok(src, "Spawned AI player " + n) : fail(src, error);
                })))
                .then(Commands.literal("remove").then(name().executes(ctx -> {
                    String n = StringArgumentType.getString(ctx, "name");
                    return AiPlayerMod.manager().remove(n)
                            ? ok(ctx.getSource(), "Removed " + n)
                            : fail(ctx.getSource(), "No AI player named " + n);
                })))
                .then(Commands.literal("list").executes(ctx -> {
                    AiManager m = AiPlayerMod.manager();
                    String list = m.all().stream().map(b -> b.memory.name + " (" + b.brain.activity() + ")")
                            .collect(Collectors.joining(", "));
                    return ok(ctx.getSource(), (m.isPaused() ? "[PAUSED] " : "")
                            + m.all().size() + " AI player(s): " + list);
                }))
                .then(Commands.literal("info").then(name().executes(ctx -> {
                    String n = StringArgumentType.getString(ctx, "name");
                    AiPlayer b = AiPlayerMod.manager().get(n);
                    if (b == null) return fail(ctx.getSource(), "No active AI player named " + n);
                    AiMemory mem = b.memory;
                    return ok(ctx.getSource(), String.format(
                            "%s: %s | health %.0f/%.0f, food %d | at %d %d %d in %s | mined %d, crafted %d, mob kills %d, deaths %d%n%s",
                            mem.name, b.brain.activity(), b.getHealth(), b.getMaxHealth(), b.getFoodData().getFoodLevel(),
                            b.blockPosition().getX(), b.blockPosition().getY(), b.blockPosition().getZ(),
                            b.level().dimension().identifier(), mem.blocksMined, mem.itemsCrafted, mem.mobKills, mem.deaths,
                            "Carrying: " + Inv.summary(b)));
                })))
                .then(Commands.literal("pause").executes(ctx -> {
                    AiPlayerMod.manager().setPaused(true);
                    return ok(ctx.getSource(), "AI players paused until /ai resume");
                }))
                .then(Commands.literal("resume").executes(ctx -> {
                    AiPlayerMod.manager().setPaused(false);
                    return ok(ctx.getSource(), "AI players resumed");
                }))
                .then(Commands.literal("reload").executes(ctx -> {
                    AiConfig.load();
                    return ok(ctx.getSource(), "AI config reloaded");
                })));
    }

    private static int ok(CommandSourceStack src, String text) {
        src.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int fail(CommandSourceStack src, String text) {
        src.sendFailure(Component.literal(text));
        return 0;
    }
}
