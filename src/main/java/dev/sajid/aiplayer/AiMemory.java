package dev.sajid.aiplayer;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Everything a bot remembers between restarts (inventory and health live in vanilla player data). */
public class AiMemory {
    public String name;
    public String dimension = "minecraft:overworld";
    public double x, y, z;
    public Long home;
    public Long craftingTable;
    public Long furnace;
    public Long deathPos;
    public String deathDimension;
    public long deathTick;
    public int deaths;
    public int mobKills;
    public int blocksMined;
    public int itemsCrafted;
    /** How many times each kind of attacker has killed this bot. */
    public Map<String, Integer> killedBy = new HashMap<>();
    public LinkedHashSet<Long> visitedChunks = new LinkedHashSet<>();
    public List<Long> dangerSpots = new ArrayList<>();
    public List<String> diary = new ArrayList<>();

    public void note(String text) {
        diary.add(text);
        while (diary.size() > 30) diary.removeFirst();
    }

    public void visit(long chunk) {
        visitedChunks.remove(chunk);
        visitedChunks.add(chunk);
        while (visitedChunks.size() > 600) visitedChunks.remove(visitedChunks.iterator().next());
    }

    public void addDanger(BlockPos pos) {
        dangerSpots.add(pos.asLong());
        while (dangerSpots.size() > 12) dangerSpots.removeFirst();
    }

    public boolean isDangerous(BlockPos pos) {
        for (long l : dangerSpots) {
            if (BlockPos.of(l).distSqr(pos) < 20 * 20) return true;
        }
        return false;
    }
}
