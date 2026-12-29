package dev.sajid.aiplayer;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.server.level.ParticleStatus;

/** A real ServerPlayer whose "client" is the Brain running on the server. */
public class AiPlayer extends ServerPlayer {
    public final AiMemory memory;
    public final FakeConnection fakeConnection = new FakeConnection();
    public Brain brain;

    public AiPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, AiMemory memory) {
        super(server, level, profile, clientInfo());
        this.memory = memory;
    }

    public static ClientInformation clientInfo() {
        // 0x7F shows every skin layer; the last flags allow server-list listing.
        return new ClientInformation("en_us", 8, ChatVisiblity.FULL, true, 0x7F, HumanoidArm.RIGHT,
                false, true, ParticleStatus.MINIMAL);
    }

    /** Vanilla waits for a client to move players. Bots are simulated by the server instead. */
    @Override
    public boolean isClientAuthoritative() {
        return false;
    }

    @Override
    public void tick() {
        double x = getX(), y = getY(), z = getZ();
        if (tickCount % 10 == 0) {
            connection.resetPosition();
            level().getChunkSource().move(this);
        }
        if (isAlive() && brain != null) {
            try {
                brain.tick();
            } catch (RuntimeException e) {
                // A bug in one bot's decisions must not take the whole server down.
                AiPlayerMod.LOG.error("AI error for {}, resetting its current task", memory.name, e);
                brain.stop();
                brain = new Brain(this, AiPlayerMod.manager());
            }
        }
        super.tick();
        doTick();
        checkMovementStatistics(getX() - x, getY() - y, getZ() - z);
    }

    @Override
    public void die(DamageSource source) {
        if (brain != null) brain.onDeath(source);
        super.die(source);
    }
}
