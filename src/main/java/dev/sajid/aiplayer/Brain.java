package dev.sajid.aiplayer;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.animal.cow.AbstractCow;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

/** Decides what a bot wants (every half second) and carries it out (every tick). */
public class Brain {
    public enum Task { EXPLORE, WOOD, STONE, COAL, IRON, FARM, HUNT, COLLECT, FIGHT, FLEE, EAT, SHELTER, SMELT, RECOVER }

    private final AiPlayer bot;
    private final AiManager manager;

    private Task task = Task.EXPLORE;
    private BlockPos goalBlock;
    private Entity goalEntity;
    private int taskTicks;

    private List<BlockPos> path = List.of();
    private int pathIndex;
    private BlockPos pathTarget;
    private int repathCooldown;
    private Vec3 lastProgressPos = Vec3.ZERO;
    private int stuckTicks;

    private BlockPos mining;
    private float miningProgress;
    private int smeltTicks;
    private int fleeTicks;
    /** Targets that could not be reached, with the tick until which to ignore them. */
    private final Map<Long, Integer> ignored = new HashMap<>();
    private final Map<Task, Integer> nextSearch = new HashMap<>();
    private int age;
    /** Creatures that could not be hit, with the tick until which to leave them be. */
    private final Map<Integer, Integer> gaveUp = new HashMap<>();
    private int noHitTicks;
    private int noHitTarget;

    public Brain(AiPlayer bot, AiManager manager) {
        this.bot = bot;
        this.manager = manager;
    }

    public String activity() {
        if (manager.isPaused()) return "paused";
        return task.name().toLowerCase() + (goalBlock != null ? " at " + goalBlock.toShortString() : "");
    }

    private ServerLevel level() {
        return bot.level();
    }

    public void stop() {
        stopMining();
        releaseControls();
        path = List.of();
    }

    public void onDeath(DamageSource source) {
        AiMemory m = bot.memory;
        Entity killer = source.getEntity();
        String by = killer != null ? killer.getType().getDescription().getString() : source.getMsgId();
        m.deaths++;
        m.killedBy.merge(by, 1, Integer::sum);
        m.deathPos = bot.blockPosition().asLong();
        m.deathDimension = level().dimension().identifier().toString();
        m.deathTick = level().getServer().getTickCount();
        m.addDanger(bot.blockPosition());
        m.note("Died to " + by + " at " + bot.blockPosition().toShortString());
        stop();
    }

    public void tick() {
        releaseControls();
        if (manager.isPaused()) return;
        age++;
        taskTicks++;
        if (repathCooldown > 0) repathCooldown--;
        if (age % 10 == 0) think();
        if (age % 40 == 0) {
            bot.memory.visit(bot.chunkPosition().pack());
            Inv.equipArmor(bot);
        }
        if (age % 15 == 0 && task != Task.FIGHT && task != Task.FLEE && !bot.isUsingItem()) craft();
        act();
        // Keep the head above water whatever else is going on.
        if (bot.isInWater() || bot.isInLava()) bot.setJumping(true);
    }

    private void releaseControls() {
        bot.zza = 0;
        bot.xxa = 0;
        bot.setJumping(false);
        bot.setSprinting(false);
    }

    // ---------------------------------------------------------------- decisions

    private void think() {
        ignored.values().removeIf(until -> until < age);
        gaveUp.values().removeIf(until -> until < age);

        LivingEntity threat = threat();
        if (threat != null) {
            boolean outmatched = bot.getHealth() <= fleeHealth(threat);
            switchTo(outmatched ? Task.FLEE : Task.FIGHT, null, threat);
            if (outmatched) fleeTicks = 100;
            return;
        }
        if (task == Task.FLEE && fleeTicks > 0) return;
        if (bot.isUsingItem()) return;

        int food = bot.getFoodData().getFoodLevel();
        boolean hurt = bot.getHealth() < bot.getMaxHealth() - 4;
        if ((food <= 15 || (hurt && food < 20)) && Inv.find(bot, s -> Inv.isFood(s, food <= 6)) >= 0) {
            switchTo(Task.EAT, null, null);
            return;
        }
        boolean weak = bot.getHealth() < 10 || !Inv.hasAny(bot, Inv.SWORDS);
        if (weak && level().isDarkOutside() && AiConfig.get().allowBuilding && Inv.count(bot, Inv.BUILDING) >= 10) {
            switchTo(Task.SHELTER, task == Task.SHELTER ? goalBlock : bot.blockPosition(), null);
            return;
        }
        // Stick with the current job until it finishes or clearly is not working.
        if (task != Task.EXPLORE && task != Task.FIGHT && task != Task.SHELTER && stillValid() && taskTicks < 600) return;
        if (task != Task.EXPLORE && taskTicks >= 600 && goalBlock != null) ignore(goalBlock);

        ItemEntity drop = nearest(ItemEntity.class, 10, e -> !e.hasPickUpDelay() && !ignored.containsKey(e.blockPosition().asLong()));
        if (drop != null && bot.getInventory().getFreeSlot() >= 0) {
            switchTo(Task.COLLECT, null, drop);
            return;
        }
        if (recover() || smelting()) return;

        int meals = Inv.count(bot, s -> Inv.isFood(s, false));
        if (meals < 5 || food < 10) {
            LivingEntity animal = nearest(LivingEntity.class, 24, e -> !e.isBaby() && isFoodAnimal(e)
                    && !e.hasCustomName() && !gaveUp.containsKey(e.getId()) && !ignored.containsKey(e.blockPosition().asLong()));
            if (animal != null) {
                switchTo(Task.HUNT, null, animal);
                return;
            }
            if (search(Task.FARM, (p, s) -> s.getBlock() instanceof CropBlock c && c.isMaxAge(s), false)) return;
        }
        if (!AiConfig.get().allowBlockBreaking) {
            explore();
            return;
        }
        int wood = Inv.count(bot, Inv.LOG) * 4 + Inv.count(bot, Inv.PLANK);
        if (wood < 16 && search(Task.WOOD, this::isTreeLog, false)) return;
        boolean pick = Inv.hasAny(bot, Inv.PICKAXES);
        if (pick && Inv.count(bot, Inv.COBBLE) < 24
                && search(Task.STONE, (p, s) -> s.is(Blocks.STONE) || s.is(Blocks.DEEPSLATE), true)) return;
        boolean stonePick = Inv.hasAny(bot, List.of(Items.STONE_PICKAXE, Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE));
        if (pick && Inv.count(bot, Inv.FUEL) < 8 && search(Task.COAL, (p, s) -> s.is(Blocks.COAL_ORE) || s.is(Blocks.DEEPSLATE_COAL_ORE), true)) return;
        if (stonePick && Inv.count(bot, Items.RAW_IRON) + Inv.count(bot, Items.IRON_INGOT) < 24
                && search(Task.IRON, (p, s) -> s.is(BlockTags.IRON_ORES), true)) return;
        if (wood < 64 && search(Task.WOOD, this::isTreeLog, false)) return;
        explore();
    }

    private boolean stillValid() {
        return switch (task) {
            case EAT -> false;
            case FLEE -> fleeTicks > 0;
            case HUNT, COLLECT -> goalEntity != null && goalEntity.isAlive() && bot.distanceToSqr(goalEntity) < 40 * 40;
            case WOOD, STONE, COAL, IRON, FARM -> goalBlock != null && !level().getBlockState(goalBlock).isAir()
                    && !ignored.containsKey(goalBlock.asLong());
            case SMELT, RECOVER -> goalBlock != null;
            default -> goalBlock != null;
        };
    }

    private void switchTo(Task next, BlockPos block, Entity entity) {
        boolean same = next == task && entity == goalEntity
                && (block == null ? goalBlock == null : block.equals(goalBlock));
        if (same) return;
        stopMining();
        task = next;
        goalBlock = block;
        goalEntity = entity;
        taskTicks = 0;
        path = List.of();
        pathTarget = null;
    }

    private boolean unreachable(Entity e) {
        // The count survives brief task changes, so re-picking the same creature does not restart it.
        if (noHitTarget != e.getId()) {
            noHitTarget = e.getId();
            noHitTicks = 0;
        }
        if (++noHitTicks <= 200) return false;
        noHitTicks = 0;
        gaveUp.put(e.getId(), age + 600);
        finish();
        return true;
    }

    private float fleeHealth(LivingEntity threat) {
        int losses = bot.memory.killedBy.getOrDefault(threat.getType().getDescription().getString(), 0);
        float base = Inv.hasAny(bot, Inv.SWORDS) || Inv.hasAny(bot, Inv.AXES) ? 7 : 12;
        if (threat instanceof Creeper && !Inv.hasAny(bot, Inv.SWORDS)) base = 20;
        return base + Math.min(losses, 4) * 1.5f;
    }

    private LivingEntity threat() {
        LivingEntity attacker = bot.getLastHurtByMob();
        if (attacker != null && attacker.isAlive() && attacker.level() == level()
                && bot.tickCount - bot.getLastHurtByMobTimestamp() < 200 && bot.distanceToSqr(attacker) < 24 * 24
                && (!(attacker instanceof Player p)
                || (AiConfig.get().fightBackAgainstPlayers && !p.isCreative() && !p.isSpectator()))) {
            return attacker;
        }
        return nearest(LivingEntity.class, 12, e -> {
            if (!(e instanceof Enemy) || gaveUp.containsKey(e.getId())) return false;
            boolean hunting = e instanceof Mob mob && mob.getTarget() == bot;
            if (e instanceof NeutralMob && !hunting) return false;
            return (hunting || bot.distanceToSqr(e) < 64) && bot.hasLineOfSight(e);
        });
    }

    private static boolean isFoodAnimal(Entity e) {
        return e instanceof AbstractCow || e instanceof Pig || e instanceof Sheep || e instanceof Chicken;
    }

    /** Only logs that belong to a natural tree, so that log buildings are left alone. */
    private boolean isTreeLog(BlockPos pos, BlockState state) {
        if (!state.is(BlockTags.LOGS) || pos.getY() > bot.getY() + 4) return false;
        BlockPos.MutableBlockPos up = pos.mutable();
        for (int i = 0; i < 10; i++) {
            up.move(0, 1, 0);
            BlockState s = level().getBlockState(up);
            if (s.is(BlockTags.LOGS)) continue;
            for (BlockPos near : BlockPos.betweenClosed(up.offset(-1, -1, -1), up.offset(1, 0, 1))) {
                BlockState leaf = level().getBlockState(near);
                if (leaf.getBlock() instanceof LeavesBlock && !leaf.getValue(LeavesBlock.PERSISTENT)) return true;
            }
            return false;
        }
        return false;
    }

    private boolean search(Task kind, BiPredicate<BlockPos, BlockState> wanted, boolean buriedToo) {
        if (age < nextSearch.getOrDefault(kind, 0)) return false;
        int r = AiConfig.get().scanRadius;
        BlockPos origin = bot.blockPosition();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                p.set(origin.getX() + x, origin.getY(), origin.getZ() + z);
                if (!Navigator.loaded(level(), p)) continue;
                for (int y = -8; y <= 8; y++) {
                    p.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
                    BlockState state = level().getBlockState(p);
                    if (state.isAir() || !wanted.test(p, state) || ignored.containsKey(p.asLong())) continue;
                    boolean exposed = Navigator.passable(level(), p.above()) || Navigator.passable(level(), p.north())
                            || Navigator.passable(level(), p.south()) || Navigator.passable(level(), p.east())
                            || Navigator.passable(level(), p.west());
                    if (!exposed && !buriedToo) continue;
                    double score = p.distSqr(origin) + y * y * 2 + (exposed ? 0 : 60);
                    if (score < bestScore) {
                        bestScore = score;
                        best = p.immutable();
                    }
                }
            }
        }
        if (best == null) {
            nextSearch.put(kind, age + 200);
            return false;
        }
        switchTo(kind, best, null);
        return true;
    }

    private void explore() {
        if (task == Task.EXPLORE && goalBlock != null && taskTicks < 900
                && bot.blockPosition().distSqr(goalBlock) > 16) return;
        BlockPos best = null;
        int bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < 8; i++) {
            double angle = bot.getRandom().nextDouble() * Math.PI * 2;
            int distance = 24 + bot.getRandom().nextInt(32);
            BlockPos c = bot.blockPosition().offset((int) (Math.cos(angle) * distance), 0, (int) (Math.sin(angle) * distance));
            if (!level().getWorldBorder().isWithinBounds(c)) continue;
            int score = bot.getRandom().nextInt(10);
            long chunk = net.minecraft.world.level.ChunkPos.pack(c.getX() >> 4, c.getZ() >> 4);
            if (!bot.memory.visitedChunks.contains(chunk)) score += 20;
            if (bot.memory.isDangerous(c)) score -= 30;
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        if (best == null) best = bot.blockPosition().offset(bot.getRandom().nextInt(17) - 8, 0, bot.getRandom().nextInt(17) - 8);
        if (Navigator.loaded(level(), best) && !level().dimensionType().hasCeiling()) {
            best = new BlockPos(best.getX(), level().getHeight(
                    net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, best.getX(), best.getZ()), best.getZ());
        }
        task = Task.EXPLORE;
        goalEntity = null;
        goalBlock = best;
        taskTicks = 0;
        path = List.of();
        pathTarget = null;
    }

    private boolean recover() {
        AiMemory m = bot.memory;
        if (m.deathPos == null) return false;
        long since = level().getServer().getTickCount() - m.deathTick;
        BlockPos pos = BlockPos.of(m.deathPos);
        if (since < 0 || since > 5500 || !level().dimension().identifier().toString().equals(m.deathDimension)
                || bot.blockPosition().distSqr(pos) > 160 * 160 || bot.blockPosition().distSqr(pos) < 9) {
            if (bot.blockPosition().distSqr(pos) < 9 || since > 5500 || since < 0) m.deathPos = null;
            return false;
        }
        switchTo(Task.RECOVER, pos, null);
        return true;
    }

    private boolean smelting() {
        if (Inv.find(bot, Inv.FUEL) < 0 || Inv.find(bot, s -> Inv.smeltResult(s) != null) < 0) return false;
        BlockPos furnace = remembered(bot.memory.furnace, Blocks.FURNACE);
        if (furnace == null) {
            bot.memory.furnace = null;
            if (Inv.count(bot, Items.FURNACE) == 0) return false;
            furnace = placeNearby(Items.FURNACE);
            if (furnace == null) return false;
            bot.memory.furnace = furnace.asLong();
        }
        switchTo(Task.SMELT, furnace, null);
        return true;
    }

    // ---------------------------------------------------------------- actions

    private void act() {
        switch (task) {
            case EAT -> eat();
            case FIGHT -> fight();
            case FLEE -> flee();
            case HUNT -> hunt();
            case COLLECT -> {
                if (goalEntity == null || !goalEntity.isAlive()) finish();
                else if (!moveTo(goalEntity.blockPosition(), 0.5, false)) {
                    ignore(goalEntity.blockPosition());
                    finish();
                }
            }
            case WOOD, STONE, COAL, IRON, FARM -> gather();
            case SHELTER -> shelter();
            case SMELT -> smelt();
            case RECOVER, EXPLORE -> {
                if (goalBlock == null) {
                    explore();
                } else if (bot.blockPosition().distSqr(goalBlock) <= 9 || !moveTo(goalBlock, 2.5, true)) {
                    if (task == Task.RECOVER) bot.memory.deathPos = null;
                    goalBlock = null;
                }
            }
        }
    }

    private void finish() {
        task = Task.EXPLORE;
        goalBlock = null;
        goalEntity = null;
        path = List.of();
        stopMining();
    }

    private void ignore(BlockPos pos) {
        ignored.put(pos.asLong(), age + 1200);
    }

    private void gather() {
        BlockPos pos = goalBlock;
        if (pos == null || level().getBlockState(pos).isAir()) {
            finish();
            return;
        }
        if (reach(pos)) {
            // Clear whatever natural terrain is in the way first.
            BlockPos target = pos;
            var hit = level().clip(new net.minecraft.world.level.ClipContext(bot.getEyePosition(), Vec3.atCenterOf(pos),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, bot));
            if (!hit.getBlockPos().equals(pos) && !level().getBlockState(hit.getBlockPos()).isAir()) {
                BlockState blocker = level().getBlockState(hit.getBlockPos());
                if (Navigator.natural(blocker) || (task == Task.WOOD && isTreeLog(hit.getBlockPos(), blocker))) {
                    target = hit.getBlockPos();
                } else {
                    ignore(pos);
                    finish();
                    return;
                }
            }
            if (mine(target) && target.equals(pos)) finish();
        } else if (!moveTo(pos, 2.5, true)) {
            ignore(pos);
            finish();
        }
    }

    private boolean reach(BlockPos pos) {
        return bot.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos)) <= 4.4 * 4.4;
    }

    /** Breaks a block at normal survival speed. Returns true once it is gone. */
    private boolean mine(BlockPos pos) {
        BlockState state = level().getBlockState(pos);
        if (state.isAir()) return true;
        if (!pos.equals(mining)) {
            stopMining();
            mining = pos.immutable();
        }
        Inv.holdBestTool(bot, state);
        look(Vec3.atCenterOf(pos));
        float step = state.getDestroyProgress(bot, level(), pos);
        if (step <= 0) {
            ignore(pos);
            return false;
        }
        miningProgress += step;
        if (age % 5 == 0) swing();
        level().destroyBlockProgress(bot.getId(), pos, (int) (Math.min(miningProgress, 1) * 9));
        if (miningProgress < 1) return false;
        boolean broken = bot.gameMode.destroyBlock(pos);
        stopMining();
        if (broken) bot.memory.blocksMined++;
        else ignore(pos);
        return broken;
    }

    private void stopMining() {
        if (mining != null) level().destroyBlockProgress(bot.getId(), mining, -1);
        mining = null;
        miningProgress = 0;
    }

    private void swing() {
        bot.swing(InteractionHand.MAIN_HAND, net.minecraft.world.item.component.SwingAnimation.DEFAULT, true);
    }

    private void eat() {
        if (bot.isUsingItem()) return;
        boolean starving = bot.getFoodData().getFoodLevel() <= 6;
        int slot = Inv.find(bot, s -> Inv.isFood(s, starving));
        if (slot < 0 || !bot.getFoodData().needsFood()) {
            finish();
            return;
        }
        Inv.hold(bot, slot);
        bot.startUsingItem(InteractionHand.MAIN_HAND);
    }

    private void fight() {
        if (!(goalEntity instanceof LivingEntity target) || !target.isAlive() || bot.distanceToSqr(target) > 24 * 24) {
            finish();
            return;
        }
        if (bot.isUsingItem()) bot.stopUsingItem();
        if (unreachable(target)) return;
        Inv.holdWeapon(bot);
        double d = bot.distanceToSqr(target);
        boolean visible = bot.hasLineOfSight(target);
        if (d > 2.8 * 2.8 || !visible) {
            // Walk (or dig) round to it; never swing through walls.
            if (!moveTo(target.blockPosition(), visible ? 1.5 : 0, true)) finish();
            bot.setSprinting(visible);
            return;
        }
        look(target.getEyePosition());
        if (bot.getAttackStrengthScale(0) >= 0.95f) {
            noHitTicks = 0;
            bot.attack(target);
            swing();
            if (!target.isAlive()) {
                bot.memory.mobKills++;
                finish();
            }
        } else if (target instanceof Creeper || d < 1.5 * 1.5) {
            bot.zza = -1; // step back between swings
        } else if (bot.onGround() && bot.getRandom().nextInt(20) == 0) {
            bot.setJumping(true);
        }
    }

    private void hunt() {
        if (!(goalEntity instanceof LivingEntity animal) || !animal.isAlive()) {
            finish();
            return;
        }
        if (unreachable(animal)) return;
        if (bot.distanceToSqr(animal) > 2.8 * 2.8 || !bot.hasLineOfSight(animal)) {
            if (!moveTo(animal.blockPosition(), 1, false)) {
                ignore(animal.blockPosition());
                finish();
            }
            return;
        }
        Inv.holdWeapon(bot);
        look(animal.getEyePosition());
        if (bot.getAttackStrengthScale(0) >= 0.95f) {
            noHitTicks = 0;
            bot.attack(animal);
            swing();
        }
    }

    private void flee() {
        fleeTicks--;
        if (goalEntity == null || !goalEntity.isAlive() || fleeTicks <= 0 || bot.distanceToSqr(goalEntity) > 24 * 24) {
            fleeTicks = 0;
            finish();
            return;
        }
        if (bot.isUsingItem()) return;
        // Eat on the run once there is some distance.
        if (bot.distanceToSqr(goalEntity) > 12 * 12 && bot.getFoodData().needsFood()) {
            int slot = Inv.find(bot, s -> Inv.isFood(s, true));
            if (slot >= 0) {
                Inv.hold(bot, slot);
                bot.startUsingItem(InteractionHand.MAIN_HAND);
                return;
            }
        }
        Vec3 away = bot.position().subtract(goalEntity.position());
        away = new Vec3(away.x, 0, away.z).normalize().scale(12);
        BlockPos to = BlockPos.containing(bot.position().add(away));
        if (pathTarget == null || pathTarget.distSqr(to) > 36) goalBlock = to;
        BlockPos target = goalBlock != null ? goalBlock : to;
        if (!moveTo(target, 2, false)) {
            // Cornered: fight instead.
            switchTo(Task.FIGHT, null, goalEntity);
            fleeTicks = 0;
        }
        bot.setSprinting(true);
    }

    private void shelter() {
        if (!level().isDarkOutside() || (bot.getHealth() >= 14 && Inv.hasAny(bot, Inv.SWORDS))) {
            finish();
            return;
        }
        BlockPos feet = goalBlock;
        if (feet == null || bot.blockPosition().distSqr(feet) > 2) {
            if (feet == null || !moveTo(feet, 0.5, true)) goalBlock = bot.blockPosition();
            return;
        }
        BlockPos[] shell = {feet.north(), feet.south(), feet.east(), feet.west(),
                feet.north().above(), feet.south().above(), feet.east().above(), feet.west().above(),
                feet.north().above(2), feet.above(2)};
        for (BlockPos p : shell) {
            if (level().getBlockState(p).canBeReplaced()) {
                if (age % 6 == 0) {
                    int slot = Inv.find(bot, Inv.BUILDING);
                    if (slot < 0) finish();
                    else place(slot, p);
                }
                return;
            }
        }
        bot.memory.home = feet.asLong();
        // Keep watch while healing.
        if (age % 30 == 0) {
            bot.setYRot(bot.getRandom().nextFloat() * 360);
            bot.setYHeadRot(bot.getYRot());
        }
        if (bot.onGround() && age % 80 == 0) swing();
    }

    private void smelt() {
        BlockPos furnace = goalBlock;
        if (furnace == null || !level().getBlockState(furnace).is(Blocks.FURNACE)) {
            bot.memory.furnace = null;
            finish();
            return;
        }
        if (!reach(furnace)) {
            if (!moveTo(furnace, 2.5, true)) {
                bot.memory.furnace = null;
                finish();
            }
            return;
        }
        look(Vec3.atCenterOf(furnace));
        if (++smeltTicks < 200) return;
        smeltTicks = 0;
        int slot = Inv.find(bot, s -> Inv.smeltResult(s) != null);
        if (slot < 0 || Inv.find(bot, Inv.FUEL) < 0) {
            finish();
            return;
        }
        // One piece of coal smelts eight items.
        var stack = bot.getInventory().getItem(slot);
        int amount = Math.min(8, stack.getCount());
        Item out = Inv.smeltResult(stack);
        stack.shrink(amount);
        Inv.take(bot, Inv.FUEL, 1);
        Inv.give(bot, out, amount);
        finish();
    }

    // ---------------------------------------------------------------- building and crafting

    private BlockPos remembered(Long stored, Block block) {
        if (stored == null) return null;
        BlockPos p = BlockPos.of(stored);
        if (bot.blockPosition().distSqr(p) > 48 * 48 || !Navigator.loaded(level(), p)) return null;
        return level().getBlockState(p).is(block) ? p : null;
    }

    private boolean place(int slot, BlockPos pos) {
        var stack = bot.getInventory().getItem(slot);
        if (!(stack.getItem() instanceof net.minecraft.world.item.BlockItem item)) return false;
        if (!level().getBlockState(pos).canBeReplaced()) return false;
        BlockState state = item.getBlock().defaultBlockState();
        if (!level().isUnobstructed(state, pos, net.minecraft.world.phys.shapes.CollisionContext.empty())) return false;
        Inv.hold(bot, slot);
        level().setBlock(pos, state, Block.UPDATE_ALL);
        level().playSound(null, pos, state.getSoundType().getPlaceSound(), net.minecraft.sounds.SoundSource.BLOCKS, 1, 0.8f);
        bot.getMainHandItem().shrink(1);
        swing();
        return true;
    }

    private BlockPos placeNearby(Item item) {
        if (!AiConfig.get().allowBuilding) return null;
        int slot = Inv.find(bot, s -> s.is(item));
        if (slot < 0) return null;
        for (BlockPos p : BlockPos.betweenClosed(bot.blockPosition().offset(-2, -1, -2), bot.blockPosition().offset(2, 1, 2))) {
            BlockPos pos = p.immutable();
            if (level().getBlockState(pos).canBeReplaced() && level().getFluidState(pos).isEmpty()
                    && !level().getBlockState(pos.below()).getCollisionShape(level(), pos.below()).isEmpty()
                    && place(slot, pos)) return pos;
        }
        return null;
    }

    private void craft() {
        BlockPos table = remembered(bot.memory.craftingTable, Blocks.CRAFTING_TABLE);
        boolean near = table != null && bot.blockPosition().distSqr(table) <= 25;
        boolean wantsTable = !Inv.hasAny(bot, Inv.PICKAXES) || !Inv.hasAny(bot, Inv.SWORDS)
                || (Inv.count(bot, Inv.COBBLE) >= 8 && !Inv.hasAny(bot, Inv.AXES))
                || Inv.count(bot, Items.IRON_INGOT) >= 3;
        if (!near && wantsTable && Inv.count(bot, Items.CRAFTING_TABLE) > 0 && bot.onGround()) {
            BlockPos placed = placeNearby(Items.CRAFTING_TABLE);
            if (placed != null) {
                bot.memory.craftingTable = placed.asLong();
                near = true;
            }
        }
        if (Inv.craftSomething(bot, near)) swing();
    }

    // ---------------------------------------------------------------- movement

    private void look(Vec3 at) {
        Vec3 d = at.subtract(bot.getEyePosition());
        float yaw = (float) (Math.toDegrees(Math.atan2(d.z, d.x)) - 90);
        float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z)));
        bot.setYRot(yaw);
        bot.setYHeadRot(yaw);
        bot.setYBodyRot(yaw);
        bot.setXRot(pitch);
    }

    /** Walks towards target. Returns false when there is no way to make progress. */
    private boolean moveTo(BlockPos target, double range, boolean mayDig) {
        boolean dig = mayDig && AiConfig.get().allowBlockBreaking;
        boolean done = path.isEmpty() || pathIndex >= path.size();
        boolean moved = pathTarget == null || pathTarget.distSqr(target) > 4;
        if (done || moved) {
            if (repathCooldown > 0) return true;
            repathCooldown = 10;
            path = Navigator.find(level(), bot.blockPosition(), target, range, dig);
            pathIndex = 0;
            pathTarget = target.immutable();
            if (path.isEmpty()) return bot.blockPosition().distSqr(target) <= (range + 1) * (range + 1);
        }

        if (bot.position().distanceToSqr(lastProgressPos) > 1) {
            lastProgressPos = bot.position();
            stuckTicks = 0;
        } else if (mining == null && ++stuckTicks > 60) {
            stuckTicks = 0;
            path = List.of();
            // A sideways hop usually frees a bot caught on a corner.
            bot.xxa = bot.getRandom().nextBoolean() ? 1 : -1;
            bot.setJumping(true);
            return false;
        }

        BlockPos next = path.get(pathIndex);
        for (BlockPos p : new BlockPos[]{next.above(), next, bot.blockPosition().above(2)}) {
            boolean needed = p.getY() <= next.getY() + 1 || next.getY() > bot.blockPosition().getY();
            if (needed && !Navigator.passable(level(), p)) {
                if (dig && Navigator.safeToDig(level(), p) && reach(p)) {
                    mine(p);
                    return true;
                }
                path = List.of();
                return true;
            }
        }
        double dx = next.getX() + 0.5 - bot.getX();
        double dz = next.getZ() + 0.5 - bot.getZ();
        double flat = dx * dx + dz * dz;
        if (flat < 0.2 && Math.abs(next.getY() - bot.getY()) < 1.2) {
            pathIndex++;
            return true;
        }
        if (flat > 16) { // knocked off the path
            path = List.of();
            return true;
        }
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
        bot.setYRot(yaw);
        bot.setYHeadRot(yaw);
        bot.setYBodyRot(yaw);
        bot.setXRot(0);
        bot.zza = 1;
        if (next.getY() > bot.getY() + 0.5 || bot.horizontalCollision) bot.setJumping(true);
        return true;
    }

    private <T extends Entity> T nearest(Class<T> type, double radius, java.util.function.Predicate<T> test) {
        T best = null;
        double bestDist = radius * radius;
        for (T e : level().getEntitiesOfClass(type, bot.getBoundingBox().inflate(radius, radius / 2, radius),
                e -> e != bot && e.isAlive())) {
            double d = bot.distanceToSqr(e);
            if (d < bestDist && test.test(e)) {
                best = e;
                bestDist = d;
            }
        }
        return best;
    }
}
