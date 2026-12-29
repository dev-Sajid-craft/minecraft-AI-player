package dev.sajid.aiplayer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Inventory helpers. Only the 36 storage slots are searched; armour is separate. */
public final class Inv {
    private Inv() {}

    private static final int SIZE = 36;

    public static final List<Item> SWORDS = List.of(Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
            Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD);
    public static final List<Item> PICKAXES = List.of(Items.NETHERITE_PICKAXE, Items.DIAMOND_PICKAXE,
            Items.IRON_PICKAXE, Items.STONE_PICKAXE, Items.GOLDEN_PICKAXE, Items.WOODEN_PICKAXE);
    public static final List<Item> AXES = List.of(Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE,
            Items.STONE_AXE, Items.GOLDEN_AXE, Items.WOODEN_AXE);

    public static final Predicate<ItemStack> LOG = s -> s.is(ItemTags.LOGS);
    public static final Predicate<ItemStack> PLANK = s -> s.is(ItemTags.PLANKS);
    public static final Predicate<ItemStack> COBBLE = s -> s.is(Items.COBBLESTONE) || s.is(Items.COBBLED_DEEPSLATE);
    public static final Predicate<ItemStack> FUEL = s -> s.is(Items.COAL) || s.is(Items.CHARCOAL);
    public static final Predicate<ItemStack> BUILDING = s -> COBBLE.test(s) || PLANK.test(s)
            || s.is(Items.DIRT) || s.is(Items.NETHERRACK);

    public static int find(AiPlayer p, Predicate<ItemStack> test) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < SIZE; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && test.test(s)) return i;
        }
        return -1;
    }

    public static int count(AiPlayer p, Predicate<ItemStack> test) {
        Inventory inv = p.getInventory();
        int n = 0;
        for (int i = 0; i < SIZE; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && test.test(s)) n += s.getCount();
        }
        return n;
    }

    public static int count(AiPlayer p, Item item) {
        return count(p, s -> s.is(item));
    }

    public static boolean hasAny(AiPlayer p, List<Item> items) {
        return find(p, s -> items.contains(s.getItem())) >= 0;
    }

    public static void take(AiPlayer p, Predicate<ItemStack> test, int amount) {
        Inventory inv = p.getInventory();
        for (int i = 0; i < SIZE && amount > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !test.test(s)) continue;
            int n = Math.min(amount, s.getCount());
            s.shrink(n);
            amount -= n;
        }
    }

    public static void give(AiPlayer p, Item item, int amount) {
        ItemStack stack = new ItemStack(item, amount);
        if (!p.getInventory().add(stack) && !stack.isEmpty()) p.spawnAtLocation(p.level(), stack);
        p.memory.itemsCrafted += amount;
    }

    /** Puts the item from the given slot into the bot's hand. */
    public static void hold(AiPlayer p, int slot) {
        if (slot < 0) return;
        Inventory inv = p.getInventory();
        if (slot < 9) {
            inv.setSelectedSlot(slot);
            return;
        }
        int hand = inv.getSelectedSlot();
        ItemStack wanted = inv.getItem(slot);
        ItemStack current = inv.getItem(hand);
        inv.setItem(slot, current);
        inv.setItem(hand, wanted);
    }

    public static void holdBestTool(AiPlayer p, BlockState state) {
        int best = -1;
        float speed = 1.0f;
        for (int i = 0; i < SIZE; i++) {
            float s = p.getInventory().getItem(i).getDestroySpeed(state);
            if (s > speed) {
                speed = s;
                best = i;
            }
        }
        hold(p, best);
    }

    public static void holdWeapon(AiPlayer p) {
        for (List<Item> list : List.of(SWORDS, AXES)) {
            for (Item item : list) {
                int slot = find(p, s -> s.is(item));
                if (slot >= 0) {
                    hold(p, slot);
                    return;
                }
            }
        }
    }

    public static boolean isFood(ItemStack s, boolean starving) {
        if (!s.has(DataComponents.FOOD)) return false;
        if (s.is(Items.PUFFERFISH) || s.is(Items.CHORUS_FRUIT) || s.is(Items.POISONOUS_POTATO)) return false;
        return starving || !(s.is(Items.ROTTEN_FLESH) || s.is(Items.SPIDER_EYE) || s.is(Items.CHICKEN));
    }

    public static boolean isBlock(ItemStack s) {
        return s.getItem() instanceof BlockItem;
    }

    private static boolean craft(AiPlayer p, Item out, int amount, Predicate<ItemStack> a, int an,
                                 Predicate<ItemStack> b, int bn) {
        if (count(p, a) < an || (b != null && count(p, b) < bn)) return false;
        take(p, a, an);
        if (b != null) take(p, b, bn);
        give(p, out, amount);
        return true;
    }

    private static Predicate<ItemStack> of(Item item) {
        return s -> s.is(item);
    }

    /** Performs at most one crafting step. tableNearby allows the 3x3 recipes. */
    public static boolean craftSomething(AiPlayer p, boolean tableNearby) {
        int planks = count(p, PLANK);
        int sticks = count(p, Items.STICK);
        boolean needTable = !tableNearby && count(p, Items.CRAFTING_TABLE) == 0;

        int log = find(p, LOG);
        if (planks < 8 && log >= 0) {
            ItemStack stack = p.getInventory().getItem(log);
            String path = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath()
                    .replace("stripped_", "").replaceAll("_(log|wood|stem|hyphae)$", "");
            Item out = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(path + "_planks"));
            if (out == Items.AIR) out = Items.OAK_PLANKS;
            stack.shrink(1);
            give(p, out, 4);
            return true;
        }
        if (needTable && craft(p, Items.CRAFTING_TABLE, 1, PLANK, 4, null, 0)) return true;
        if (sticks < 4 && craft(p, Items.STICK, 4, PLANK, 2, null, 0)) return true;
        if (count(p, Items.TORCH) < 8 && craft(p, Items.TORCH, 4, FUEL, 1, of(Items.STICK), 1)) return true;
        if (!tableNearby) return false;

        Predicate<ItemStack> stick = of(Items.STICK);
        Predicate<ItemStack> iron = of(Items.IRON_INGOT);
        if (!hasAny(p, PICKAXES) && craft(p, Items.WOODEN_PICKAXE, 1, PLANK, 3, stick, 2)) return true;
        if (!hasAny(p, SWORDS) && craft(p, Items.WOODEN_SWORD, 1, PLANK, 2, stick, 1)) return true;
        if (!hasAny(p, List.of(Items.STONE_PICKAXE, Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE))
                && craft(p, Items.STONE_PICKAXE, 1, COBBLE, 3, stick, 2)) return true;
        if (!hasAny(p, List.of(Items.STONE_SWORD, Items.IRON_SWORD, Items.DIAMOND_SWORD))
                && craft(p, Items.STONE_SWORD, 1, COBBLE, 2, stick, 1)) return true;
        if (!hasAny(p, AXES) && craft(p, Items.STONE_AXE, 1, COBBLE, 3, stick, 2)) return true;
        if (!hasAny(p, List.of(Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE))
                && craft(p, Items.IRON_PICKAXE, 1, iron, 3, stick, 2)) return true;
        if (!hasAny(p, List.of(Items.IRON_SWORD, Items.DIAMOND_SWORD))
                && craft(p, Items.IRON_SWORD, 1, iron, 2, stick, 1)) return true;
        if (p.getItemBySlot(EquipmentSlot.CHEST).isEmpty() && count(p, Items.IRON_CHESTPLATE) == 0
                && craft(p, Items.IRON_CHESTPLATE, 1, iron, 8, null, 0)) return true;
        if (p.getItemBySlot(EquipmentSlot.LEGS).isEmpty() && count(p, Items.IRON_LEGGINGS) == 0
                && craft(p, Items.IRON_LEGGINGS, 1, iron, 7, null, 0)) return true;
        if (p.getItemBySlot(EquipmentSlot.HEAD).isEmpty() && count(p, Items.IRON_HELMET) == 0
                && craft(p, Items.IRON_HELMET, 1, iron, 5, null, 0)) return true;
        if (p.getItemBySlot(EquipmentSlot.FEET).isEmpty() && count(p, Items.IRON_BOOTS) == 0
                && craft(p, Items.IRON_BOOTS, 1, iron, 4, null, 0)) return true;
        if (hasAny(p, PICKAXES) && count(p, Items.FURNACE) == 0 && p.memory.furnace == null
                && count(p, Items.RAW_IRON) > 0 && craft(p, Items.FURNACE, 1, COBBLE, 8, null, 0)) return true;
        return count(p, Items.WHEAT) >= 3 && craft(p, Items.BREAD, 1, of(Items.WHEAT), 3, null, 0);
    }

    /** What a furnace turns this into, or null. */
    public static Item smeltResult(ItemStack s) {
        if (s.is(Items.RAW_IRON)) return Items.IRON_INGOT;
        if (s.is(Items.BEEF)) return Items.COOKED_BEEF;
        if (s.is(Items.PORKCHOP)) return Items.COOKED_PORKCHOP;
        if (s.is(Items.CHICKEN)) return Items.COOKED_CHICKEN;
        if (s.is(Items.MUTTON)) return Items.COOKED_MUTTON;
        return null;
    }

    public static void equipArmor(AiPlayer p) {
        wear(p, EquipmentSlot.HEAD, List.of(Items.DIAMOND_HELMET, Items.IRON_HELMET, Items.LEATHER_HELMET));
        wear(p, EquipmentSlot.CHEST, List.of(Items.DIAMOND_CHESTPLATE, Items.IRON_CHESTPLATE, Items.LEATHER_CHESTPLATE));
        wear(p, EquipmentSlot.LEGS, List.of(Items.DIAMOND_LEGGINGS, Items.IRON_LEGGINGS, Items.LEATHER_LEGGINGS));
        wear(p, EquipmentSlot.FEET, List.of(Items.DIAMOND_BOOTS, Items.IRON_BOOTS, Items.LEATHER_BOOTS));
    }

    private static void wear(AiPlayer p, EquipmentSlot slot, List<Item> options) {
        if (!p.getItemBySlot(slot).isEmpty()) return;
        for (Item item : options) {
            int i = find(p, s -> s.is(item));
            if (i >= 0) {
                p.setItemSlot(slot, p.getInventory().getItem(i).split(1));
                return;
            }
        }
    }

    public static String summary(AiPlayer p) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        for (int i = 0; i < SIZE; i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (!s.isEmpty()) totals.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).getPath(), s.getCount(), Integer::sum);
        }
        return totals.isEmpty() ? "nothing" : totals.entrySet().stream()
                .map(e -> e.getValue() + " " + e.getKey()).collect(Collectors.joining(", "));
    }
}
