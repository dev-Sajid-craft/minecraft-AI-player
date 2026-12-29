package dev.sajid.aiplayer.test;

import dev.sajid.aiplayer.AiManager;
import dev.sajid.aiplayer.AiPlayer;
import dev.sajid.aiplayer.AiPlayerMod;
import dev.sajid.aiplayer.Inv;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;

/** One bot goes through its whole life while no human is connected. */
public class AiPlayerGameTest {
    private static final String NAME = "Tester";

    private int phase;
    private int ticks;
    private double walked;
    private Vec3 last;
    private LivingEntity zombie;
    private int planksBefore;

    @GameTest(maxTicks = 6000, skyAccess = true)
    public void botPlaysWithNobodyOnline(GameTestHelper helper) {
        AiManager manager = AiPlayerMod.manager();
        ServerLevel level = helper.getLevel();
        BlockPos start = helper.absolutePos(new BlockPos(0, 1, 0)).offset(60, 0, 60);
        String error = manager.spawn(NAME, level, start);
        check(helper, error == null, "spawn failed: " + error);
        check(helper, level.getServer().getPlayerList().getPlayerCount() == 1, "bot is not in the player list");
        check(helper, mixinApplied(), "empty-server pause mixin did not apply");

        helper.onEachTick(() -> {
            ticks++;
            AiPlayer bot = manager.get(NAME);
            if (bot != null) {
                if (last != null && bot.position().distanceTo(last) < 2) walked += bot.position().distanceTo(last);
                last = bot.position();
            }
            if (ticks % 200 == 0 && bot != null) {
                AiPlayerMod.LOG.info("TEST phase {} tick {} walked {} at {} doing {} carrying {}", phase, ticks,
                        (int) walked, bot.blockPosition().toShortString(), bot.brain.activity(), Inv.summary(bot));
            }
            if (ticks % 100 == 0 && phase == 2 && bot != null) {
                AiPlayerMod.LOG.info("TEST zombie at {} alive {} hp {} bot {} sees {}", zombie.position(), zombie.isAlive(),
                        zombie.getHealth(), bot.position(), bot.hasLineOfSight(zombie));
                for (int y = -1; y <= 2; y++) {
                    StringBuilder row = new StringBuilder();
                    for (int x = -1; x <= 4; x++) row.append(level.getBlockState(bot.blockPosition().offset(x, y, 0)).getBlock().getName().getString()).append(" | ");
                    AiPlayerMod.LOG.info("TEST row y{}: {}", y, row);
                }
            }
            switch (phase) {
                case 0 -> { // wanders on its own
                    if (walked > 30) {
                        plantTree(level, bot.blockPosition().offset(4, 0, 0));
                        next(helper, "walked " + (int) walked);
                    }
                }
                case 1 -> { // chops the tree and crafts
                    if (Inv.count(bot, Inv.PLANK) + Inv.count(bot, Items.CRAFTING_TABLE) > 0 && bot.memory.blocksMined >= 3
                            && bot.memory.craftingTable != null && Inv.hasAny(bot, Inv.PICKAXES)) {
                        bot.getInventory().add(new ItemStack(Items.IRON_SWORD));
                        zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
                        // Deliberately on the far side of the tree stump area: the bot has to get to it.
                        zombie.snapTo(bot.getX() + 3, bot.getY(), bot.getZ(), 0, 0);
                        // A helmet stops it burning in daylight, which would hide a bot that does not fight.
                        zombie.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
                        level.addFreshEntity(zombie);
                        next(helper, "gathered wood and crafted: " + Inv.summary(bot));
                    }
                }
                case 2 -> { // defends itself
                    if (bot != null && bot.memory.mobKills > 0) {
                        bot.getFoodData().setFoodLevel(8);
                        bot.getInventory().add(new ItemStack(Items.BREAD, 5));
                        next(helper, "killed a zombie");
                    }
                }
                case 3 -> { // eats when hungry
                    if (bot.getFoodData().getFoodLevel() > 12) {
                        planksBefore = Inv.count(bot, Items.BREAD);
                        manager.shutdown();
                        check(helper, level.getServer().getPlayerList().getPlayerCount() == 0, "bot still listed after stop");
                        manager.restore();
                        AiPlayer back = manager.get(NAME);
                        check(helper, back != null, "bot was not restored");
                        check(helper, Inv.count(back, Items.BREAD) == planksBefore && Inv.hasAny(back, Inv.SWORDS),
                                "inventory not restored: " + Inv.summary(back));
                        last = null;
                        next(helper, "ate, saved and restored");
                    }
                }
                case 4 -> { // respawns after death
                    bot.kill(level);
                    next(helper, "killed bot");
                }
                case 5 -> {
                    if (bot != null && bot.isAlive()) {
                        check(helper, bot.memory.deaths == 1, "death was not remembered");
                        walked = 0;
                        last = null;
                        next(helper, "respawned");
                    }
                }
                case 6 -> { // keeps playing afterwards
                    if (walked > 20) {
                        manager.setPaused(true);
                        ticks = 0;
                        next(helper, "walking again after respawn");
                    }
                }
                case 7 -> {
                    if (ticks == 40) last = bot.position();
                    if (ticks == 140) {
                        check(helper, bot.brain.activity().equals("paused"), "not paused");
                        manager.setPaused(false);
                        manager.remove(NAME);
                        check(helper, manager.get(NAME) == null, "remove failed");
                        AiPlayerMod.LOG.info("TEST all phases passed");
                        phase++;
                        helper.succeed();
                    }
                }
                default -> {}
            }
        });
    }

    private void next(GameTestHelper helper, String done) {
        AiPlayerMod.LOG.info("TEST passed phase {}: {} (tick {})", phase, done, ticks);
        phase++;
    }

    private static void check(GameTestHelper helper, boolean ok, String message) {
        if (!ok) helper.fail(Component.literal(message));
    }

    private static boolean mixinApplied() {
        try {
            Class<?> type = Class.forName("net.minecraft.server.dedicated.DedicatedServer");
            return Arrays.stream(type.getDeclaredMethods()).anyMatch(m -> m.getName().contains("neverPause"));
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private static void plantTree(ServerLevel level, BlockPos base) {
        for (BlockPos p : BlockPos.betweenClosed(base.offset(-2, 3, -2), base.offset(2, 4, 2))) {
            level.setBlockAndUpdate(p, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.DISTANCE, 1));
        }
        for (int y = 0; y < 5; y++) level.setBlockAndUpdate(base.above(y), Blocks.OAK_LOG.defaultBlockState());
    }
}
