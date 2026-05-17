package com.example.fakeplayers;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

/**
 * Main entry point for the FakePlayers mod.
 *
 * No Mixins are used.  Everything is driven by Fabric API events:
 * - {@link ServerPlayConnectionEvents#JOIN}   – real player connects
 * - {@link ServerPlayConnectionEvents#DISCONNECT} – real player leaves
 * - {@link ServerLifecycleEvents#SERVER_STARTED} – initialise manager
 * - {@link ServerLifecycleEvents#SERVER_STOPPING} – clean up
 */
public class FakePlayersMod implements ModInitializer {

    @Override
    public void onInitialize() {

        // ── Real player tracking ──────────────────────────────────────

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
            FakePlayerManager.getInstance().onRealPlayerJoin(handler.getPlayer())
        );

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
            FakePlayerManager.getInstance().onRealPlayerLeave(handler.getPlayer())
        );

        // ── Manager lifecycle ─────────────────────────────────────────

        ServerLifecycleEvents.SERVER_STARTED.register(server ->
            FakePlayerManager.getInstance().initialize(server)
        );

        ServerLifecycleEvents.SERVER_STOPPING.register(server ->
            FakePlayerManager.getInstance().shutdown()
        );
    }
}
