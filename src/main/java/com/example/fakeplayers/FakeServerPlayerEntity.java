package com.example.fakeplayers;

import com.mojang.authlib.GameProfile;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.DimensionTransition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;

/**
 * A minimal ServerPlayer with a real {@link EmbeddedChannel} so that
 * plugins like ProtocolLib see a valid network stack.  No entity is
 * spawned, no chunks are loaded, no AI runs.
 */
public class FakeServerPlayerEntity extends ServerPlayer {

    private static final Logger LOGGER =
        LoggerFactory.getLogger("FakePlayers");

    private boolean dummyConnectionAttached;

    public FakeServerPlayerEntity(MinecraftServer server,
                                  GameProfile gameProfile) {
        super(server, server.overworld(), gameProfile,
              ClientInformation.createDefault());
        injectDummyConnection(server);
    }

    // ── Connection injection ──────────────────────────────────────────

    private void injectDummyConnection(MinecraftServer server) {
        try {
            // EmbeddedChannel has a real pipeline, event loop, and
            // attributes — ProtocolLib requires all three.
            Channel channel = new EmbeddedChannel();

            Connection conn = new Connection(PacketFlow.SERVERBOUND);
            setFieldByType(conn, Connection.class, Channel.class, channel);

            CommonListenerCookie cookie = new CommonListenerCookie(
                getGameProfile(), 1,
                ClientInformation.createDefault(), false);
            ServerGamePacketListenerImpl listener =
                new ServerGamePacketListenerImpl(server, conn, this, cookie);

            setFieldByType(this, ServerPlayer.class,
                ServerGamePacketListenerImpl.class, listener);
            dummyConnectionAttached = true;
            LOGGER.debug("Dummy connection attached for {}",
                getGameProfile().getName());
        } catch (Exception e) {
            LOGGER.warn("Failed to attach dummy connection for {}: {}",
                getGameProfile().getName(), e.getMessage());
        }
    }

    public boolean hasDummyConnection() {
        return dummyConnectionAttached;
    }

    // ── Reflection ────────────────────────────────────────────────────

    private static void setFieldByType(Object target, Class<?> owner,
                                        Class<?> fieldType, Object value)
            throws ReflectiveOperationException {
        for (Field f : owner.getDeclaredFields()) {
            if (fieldType.isAssignableFrom(f.getType())
                || (fieldType.isPrimitive()
                    && f.getType() == fieldType)) {
                f.setAccessible(true);
                f.set(target, value);
                return;
            }
        }
        throw new NoSuchFieldException(
            "No " + fieldType.getSimpleName() + " in " + owner.getSimpleName());
    }

    // ── Tick prevention ───────────────────────────────────────────────

    @Override public void tick()             { /* no-op */ }
    @Override public void doTick()           { /* no-op */ }
    @Override protected void serverAiStep()  { /* no-op */ }
    @Override public void rideTick()         { /* no-op */ }
    @Override public boolean isAlwaysTicking() { return false; }
    @Override public void baseTick()         { /* no-op */ }

    // ── Teleport / dimension ──────────────────────────────────────────

    @Override
    public Entity changeDimension(DimensionTransition t) { return this; }
    @Override public void teleportTo(double x, double y, double z) {}
    @Override public void teleportRelative(double x, double y, double z) {}

    // ── Lifecycle ─────────────────────────────────────────────────────

    @Override
    public void remove(Entity.RemovalReason reason) {
        if (this.level().isClientSide) super.remove(reason);
    }
    @Override public void die(DamageSource s) {}
    @Override public boolean hurt(DamageSource s, float a) { return false; }
    @Override public void attack(Entity t) {}

    // ── Game mode ─────────────────────────────────────────────────────

    @Override public boolean isSpectator() { return false; }
    @Override public boolean isCreative()  { return false; }
}
