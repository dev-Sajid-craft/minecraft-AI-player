package dev.sajid.aiplayer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** Bounded A* over feet positions: walking, stepping up, dropping, swimming and digging natural blocks. */
public final class Navigator {
    private Navigator() {}

    private static final class Node implements Comparable<Node> {
        final BlockPos pos;
        Node parent;
        double cost, total;

        Node(BlockPos pos) {
            this.pos = pos;
        }

        @Override
        public int compareTo(Node o) {
            return Double.compare(total, o.total);
        }
    }

    public static boolean loaded(ServerLevel level, BlockPos pos) {
        return level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    public static boolean dangerous(ServerLevel level, BlockPos pos) {
        BlockState s = level.getBlockState(pos);
        return s.getFluidState().is(FluidTags.LAVA) || s.is(BlockTags.FIRE) || s.is(Blocks.CACTUS)
                || s.is(Blocks.SWEET_BERRY_BUSH) || s.is(Blocks.MAGMA_BLOCK) || s.is(BlockTags.CAMPFIRES)
                || s.is(Blocks.POWDER_SNOW);
    }

    public static boolean passable(ServerLevel level, BlockPos pos) {
        return !dangerous(level, pos) && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    private static boolean water(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getFluidState().is(FluidTags.WATER);
    }

    private static boolean floor(ServerLevel level, BlockPos pos) {
        return !dangerous(level, pos) && !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    public static boolean standable(ServerLevel level, BlockPos pos) {
        return passable(level, pos) && passable(level, pos.above())
                && (floor(level, pos.below()) || water(level, pos));
    }

    /** Terrain a bot may tunnel through. Deliberately excludes anything players usually build with. */
    public static boolean natural(BlockState s) {
        if (s.getBlock() instanceof LeavesBlock) return !s.getValue(LeavesBlock.PERSISTENT);
        return s.is(BlockTags.DIRT) || s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(BlockTags.BASE_STONE_NETHER)
                || s.is(BlockTags.SAND) || s.is(Blocks.GRAVEL) || s.is(Blocks.GRASS_BLOCK)
                || s.is(Blocks.SANDSTONE) || s.is(Blocks.SNOW_BLOCK);
    }

    /** A block that can be dug without releasing liquid or dropping gravel on the bot. */
    public static boolean safeToDig(ServerLevel level, BlockPos pos) {
        if (!natural(level.getBlockState(pos))) return false;
        for (Direction d : Direction.values()) {
            if (d != Direction.DOWN && !level.getBlockState(pos.relative(d)).getFluidState().isEmpty()) return false;
        }
        return true;
    }

    /** Extra cost of occupying a block, or -1 if impossible. */
    private static double clearCost(ServerLevel level, BlockPos pos, boolean dig) {
        if (passable(level, pos)) return 0;
        return dig && safeToDig(level, pos) ? 5 : -1;
    }

    /**
     * Returns the steps towards target, ending within range of it where possible. If the search budget
     * runs out the path leads to the closest position found, so long journeys happen in legs.
     */
    public static List<BlockPos> find(ServerLevel level, BlockPos start, BlockPos target, double range, boolean dig) {
        PriorityQueue<Node> open = new PriorityQueue<>();
        Map<BlockPos, Node> seen = new HashMap<>();
        Node first = new Node(start);
        first.total = dist(start, target);
        open.add(first);
        seen.put(start, first);
        Node best = first;
        double bestDist = first.total;
        int budget = AiConfig.get().pathSearchLimit;

        while (!open.isEmpty() && budget-- > 0) {
            Node node = open.poll();
            double d = dist(node.pos, target);
            if (d < bestDist) {
                bestDist = d;
                best = node;
            }
            if (d <= range) {
                best = node;
                break;
            }
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos side = node.pos.relative(dir);
                if (!loaded(level, side)) continue;
                for (int dy = 1; dy >= -3; dy--) {
                    BlockPos next = side.above(dy);
                    if (!floor(level, next.below()) && !water(level, next)) continue;
                    double feet = clearCost(level, next, dig);
                    double head = clearCost(level, next.above(), dig);
                    if (feet < 0 || head < 0) continue;
                    double extra = feet + head;
                    if (dy == 1) {
                        double jump = clearCost(level, node.pos.above(2), dig);
                        if (jump < 0) continue;
                        extra += jump + 0.5;
                    } else if (dy < 0) {
                        boolean clear = true;
                        for (int y = 1; y >= dy + 2; y--) {
                            if (!passable(level, side.above(y))) {
                                clear = false;
                                break;
                            }
                        }
                        if (!clear) continue;
                        extra += -dy * 0.4;
                    }
                    if (water(level, next)) extra += 2;
                    relax(open, seen, node, next, 1 + extra, target);
                    break;
                }
            }
            // Swimming straight up, or digging a staircase down towards a lower target.
            if (water(level, node.pos) && passable(level, node.pos.above())) {
                relax(open, seen, node, node.pos.above(), 1.5, target);
            }
            if (dig && target.getY() < node.pos.getY() - 1) {
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockPos next = node.pos.relative(dir).below();
                    if (!loaded(level, next) || !floor(level, next.below())) continue;
                    double a = clearCost(level, next, true);
                    double b = clearCost(level, next.above(), true);
                    double c = clearCost(level, next.above(2), true);
                    if (a >= 0 && b >= 0 && c >= 0) relax(open, seen, node, next, 1.5 + a + b + c, target);
                }
            }
        }
        List<BlockPos> path = new ArrayList<>();
        for (Node n = best; n != null && n.parent != null; n = n.parent) path.add(n.pos);
        Collections.reverse(path);
        return path;
    }

    private static void relax(PriorityQueue<Node> open, Map<BlockPos, Node> seen, Node from, BlockPos pos,
                              double step, BlockPos target) {
        double cost = from.cost + step;
        Node old = seen.get(pos);
        if (old != null && old.cost <= cost) return;
        Node n = new Node(pos);
        n.parent = from;
        n.cost = cost;
        n.total = cost + dist(pos, target) * 1.2;
        seen.put(pos, n);
        open.add(n);
    }

    private static double dist(BlockPos a, BlockPos b) {
        return Math.sqrt(a.distSqr(b));
    }
}
