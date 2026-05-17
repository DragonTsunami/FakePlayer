package com.example.fakeplayers;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.GameType;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Wraps a FakeServerPlayerEntity and manages adding/removing it from
 * PlayerList.players and the UUID map.
 */
public class FakePlayerInstance {

    private static Field cachedUUIDMapField;

    private final FakeServerPlayerEntity fakePlayer;
    private final String name;
    private final UUID uuid;

    /** Standard constructor — generates a deterministic UUID from the name. */
    public FakePlayerInstance(MinecraftServer server, String name) {
        this.name = name;
        this.uuid = UUID.nameUUIDFromBytes(
            ("FakePlayer:" + name).getBytes(StandardCharsets.UTF_8)
        );
        GameProfile profile = new GameProfile(uuid, name);
        this.fakePlayer = new FakeServerPlayerEntity(server, profile);
    }

    /** Constructor for recycling an inactive real player's identity. */
    public FakePlayerInstance(MinecraftServer server, String name, UUID uuid) {
        this.name = name;
        this.uuid = uuid;
        GameProfile profile = new GameProfile(uuid, name);
        this.fakePlayer = new FakeServerPlayerEntity(server, profile);
    }

    public String getName()              { return name; }
    public UUID   getUuid()              { return uuid; }
    public ServerPlayer getFakePlayer()  { return fakePlayer; }

    // ── Public API ────────────────────────────────────────────────────

    public void addToPlayerList(MinecraftServer server) {
        PlayerList playerList = server.getPlayerList();

        playerList.getPlayers().add(fakePlayer);
        injectIntoUUIDMap(playerList, true);

        playerList.broadcastAll(
            new ClientboundPlayerInfoUpdatePacket(EnumSet.of(
                ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
                ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY
            ), List.of(fakePlayer)));
    }

    public void removeFromPlayerList(MinecraftServer server) {
        PlayerList playerList = server.getPlayerList();

        playerList.getPlayers().remove(fakePlayer);
        injectIntoUUIDMap(playerList, false);

        playerList.broadcastAll(
            new ClientboundPlayerInfoRemovePacket(List.of(uuid))
        );
    }

    // ── UUID map injection ────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    private void injectIntoUUIDMap(PlayerList playerList, boolean add) {
        try {
            Map<UUID, ServerPlayer> map = getUUIDMap(playerList);
            if (add) map.put(uuid, fakePlayer);
            else    map.remove(uuid);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(
                "Failed to " + (add ? "inject" : "remove")
                + " fake player in PlayerList UUID map", e
            );
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, ServerPlayer> getUUIDMap(PlayerList playerList)
            throws ReflectiveOperationException {
        if (cachedUUIDMapField != null) {
            return (Map<UUID, ServerPlayer>) cachedUUIDMapField.get(playerList);
        }
        for (Field field : PlayerList.class.getDeclaredFields()) {
            if (Map.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                Object val = field.get(playerList);
                if (val instanceof Map<?, ?> map) {
                    if (!map.isEmpty()) {
                        Map.Entry<?, ?> e = map.entrySet().iterator().next();
                        if (e.getKey() instanceof UUID
                            && e.getValue() instanceof ServerPlayer) {
                            cachedUUIDMapField = field;
                            return (Map<UUID, ServerPlayer>) val;
                        }
                    }
                    if (field.getName().toLowerCase(Locale.ROOT).contains("uuid")) {
                        cachedUUIDMapField = field;
                        return (Map<UUID, ServerPlayer>) val;
                    }
                }
            }
        }
        throw new NoSuchFieldException(
            "No Map<UUID, ServerPlayer> field found in PlayerList"
        );
    }

    // ── Equality ──────────────────────────────────────────────────────

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof FakePlayerInstance that)) return false;
        return uuid.equals(that.uuid);
    }

    @Override
    public int hashCode() {
        return uuid.hashCode();
    }
}
