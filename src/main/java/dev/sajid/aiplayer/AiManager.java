package dev.sajid.aiplayer;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public class AiManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private final MinecraftServer server;
    private final Path dir;
    private final Map<String, AiPlayer> bots = new LinkedHashMap<>();
    /** Bots waiting to come back (dead or kicked), with the tick at which they return. */
    private final Map<String, Pending> pending = new HashMap<>();
    private boolean paused;
    private int ticks;

    private record Pending(AiMemory memory, boolean respawn, int atTick) {}

    public AiManager(MinecraftServer server) {
        this.server = server;
        this.dir = server.getWorldPath(LevelResource.ROOT).resolve("ai_players");
    }

    public boolean hasBots() {
        return !bots.isEmpty() || !pending.isEmpty();
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean value) {
        paused = value;
    }

    public AiPlayer get(String name) {
        return bots.get(name.toLowerCase(Locale.ROOT));
    }

    public List<AiPlayer> all() {
        return new ArrayList<>(bots.values());
    }

    /** Returns null on success, otherwise the reason it failed. */
    public String spawn(String name, ServerLevel level, BlockPos near) {
        if (!NAME.matcher(name).matches()) return "Names must be 3-16 letters, digits or underscores";
        String key = name.toLowerCase(Locale.ROOT);
        if (bots.containsKey(key) || pending.containsKey(key)) return name + " already exists";
        if (server.getPlayerList().getPlayer(name) != null) return "A player named " + name + " is online";
        if (bots.size() + pending.size() >= AiConfig.get().maxAiPlayers) return "AI player limit reached (see config)";
        AiMemory memory = read(key);
        boolean returning = memory != null;
        if (memory == null) {
            memory = new AiMemory();
            memory.name = name;
        }
        if (near != null) {
            memory.dimension = level.dimension().identifier().toString();
            BlockPos spot = surface(level, near);
            memory.x = spot.getX() + 0.5;
            memory.y = spot.getY();
            memory.z = spot.getZ() + 0.5;
        }
        join(memory, false, near != null || !returning);
        save(memory);
        return null;
    }

    public boolean remove(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        AiPlayer bot = bots.remove(key);
        Pending waiting = pending.remove(key);
        if (bot == null && waiting == null) return false;
        if (bot != null) leave(bot);
        try {
            // Keep the progress so that spawning the same name again resumes it.
            Path file = dir.resolve(key + ".json");
            if (Files.exists(file)) Files.move(file, dir.resolve(key + ".removed"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            AiPlayerMod.LOG.error("Could not archive {}", key, e);
        }
        return true;
    }

    public void restore() {
        try {
            Files.createDirectories(dir);
            List<Path> files;
            try (Stream<Path> s = Files.list(dir)) {
                files = s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
            }
            for (Path file : files) {
                String key = file.getFileName().toString().replace(".json", "");
                AiMemory memory = read(key);
                if (memory != null && !bots.containsKey(key)) join(memory, false, false);
            }
        } catch (IOException | RuntimeException e) {
            AiPlayerMod.LOG.error("Could not restore AI players", e);
        }
        for (String name : AiConfig.get().autoSpawn) {
            if (get(name) == null) {
                String error = spawn(name, server.overworld(), spawnPoint());
                if (error != null) AiPlayerMod.LOG.warn("autoSpawn {}: {}", name, error);
            }
        }
        AiPlayerMod.LOG.info("{} AI player(s) active", bots.size());
    }

    public void tick() {
        ticks++;
        for (AiPlayer bot : all()) {
            String key = bot.memory.name.toLowerCase(Locale.ROOT);
            boolean kicked = bot.fakeConnection.wasKicked() || server.getPlayerList().getPlayer(bot.getUUID()) != bot;
            boolean dead = bot.isDeadOrDying() && bot.deathTime >= 20;
            if (kicked || dead) {
                bots.remove(key);
                record(bot);
                leave(bot);
                int delay = (kicked ? 30 : Math.max(1, AiConfig.get().respawnDelaySeconds)) * 20;
                pending.put(key, new Pending(bot.memory, dead, ticks + delay));
            }
        }
        for (var entry : new ArrayList<>(pending.entrySet())) {
            Pending p = entry.getValue();
            if (ticks >= p.atTick && server.getPlayerList().getPlayer(p.memory.name) == null) {
                pending.remove(entry.getKey());
                join(p.memory, p.respawn, p.respawn);
            }
        }
        if (ticks % 600 == 0) saveAll();
    }

    public void shutdown() {
        for (AiPlayer bot : all()) {
            record(bot);
            leave(bot);
        }
        bots.clear();
        pending.clear();
    }

    public void saveAll() {
        for (AiPlayer bot : bots.values()) record(bot);
    }

    private void record(AiPlayer bot) {
        AiMemory m = bot.memory;
        if (bot.isAlive()) {
            m.dimension = bot.level().dimension().identifier().toString();
            m.x = bot.getX();
            m.y = bot.getY();
            m.z = bot.getZ();
        }
        save(m);
    }

    private void join(AiMemory memory, boolean respawn, boolean reposition) {
        java.util.UUID id = UUIDUtil.createOfflinePlayerUUID(memory.name);
        if (respawn) {
            BlockPos spot = surface(server.overworld(), spawnPoint());
            memory.dimension = "minecraft:overworld";
            memory.x = spot.getX() + 0.5;
            memory.y = spot.getY();
            memory.z = spot.getZ() + 0.5;
        }
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(memory.dimension)));
        if (level == null) level = server.overworld();

        AiPlayer bot = new AiPlayer(server, level, new GameProfile(id, memory.name), memory);
        CompoundTag data = server.getPlayerList().loadPlayerData(new NameAndId(id, memory.name)).orElse(null);
        if (data != null) {
            try (var reporter = new ProblemReporter.ScopedCollector(AiPlayerMod.LOG)) {
                bot.load(TagValueInput.create(reporter, server.registryAccess(), data));
            }
        }
        level.getChunk(BlockPos.containing(memory.x, memory.y, memory.z));
        bot.setPos(memory.x, memory.y, memory.z);
        server.getPlayerList().placeNewPlayer(bot.fakeConnection, bot,
                CommonListenerCookie.createInitial(bot.getGameProfile(), false));
        bot.connection.teleport(memory.x, memory.y, memory.z, bot.getYRot(), 0);
        bot.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        if (data == null) bot.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        if (respawn || bot.getHealth() <= 0) {
            bot.setHealth(bot.getMaxHealth());
            bot.getFoodData().setFoodLevel(20);
            bot.getFoodData().setSaturation(5);
            bot.clearFire();
            bot.fallDistance = 0;
            bot.deathTime = 0;
        }
        bot.brain = new Brain(bot, this);
        bots.put(memory.name.toLowerCase(Locale.ROOT), bot);
    }

    private void leave(AiPlayer bot) {
        if (bot.brain != null) bot.brain.stop();
        if (server.getPlayerList().getPlayer(bot.getUUID()) == bot) server.getPlayerList().remove(bot);
    }

    private BlockPos spawnPoint() {
        return server.overworld().getRespawnData().pos();
    }

    private static BlockPos surface(ServerLevel level, BlockPos near) {
        level.getChunk(near);
        if (Navigator.standable(level, near)) return near;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, near.getX(), near.getZ());
        return level.dimensionType().hasCeiling() ? near : new BlockPos(near.getX(), y, near.getZ());
    }

    private AiMemory read(String key) {
        for (String suffix : new String[]{".json", ".removed"}) {
            Path file = dir.resolve(key + suffix);
            if (!Files.exists(file)) continue;
            try {
                AiMemory m = GSON.fromJson(Files.readString(file), AiMemory.class);
                if (m != null && m.name != null && NAME.matcher(m.name).matches()) return m;
            } catch (IOException | RuntimeException e) {
                AiPlayerMod.LOG.error("Could not read {}", file, e);
            }
        }
        return null;
    }

    private void save(AiMemory memory) {
        String key = memory.name.toLowerCase(Locale.ROOT);
        try {
            Files.createDirectories(dir);
            Path tmp = dir.resolve(key + ".tmp");
            Files.writeString(tmp, GSON.toJson(memory));
            Files.move(tmp, dir.resolve(key + ".json"), StandardCopyOption.REPLACE_EXISTING);
            Files.deleteIfExists(dir.resolve(key + ".removed"));
        } catch (IOException e) {
            AiPlayerMod.LOG.error("Could not save {}", key, e);
        }
    }
}
