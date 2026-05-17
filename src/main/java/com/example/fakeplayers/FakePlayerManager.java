package com.example.fakeplayers;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;

/**
 * Manages the lifecycle of fake players.
 *
 * Strategy:
 * - Fake count = real player count * 2.
 * - Fixed-name fake players are capped at 50.
 * - Any slots beyond 50 are filled with registered players who
 *   haven't logged in for 30+ days, using their real UUID and name.
 * - If an inactive player returns, their fake is automatically removed.
 */
public class FakePlayerManager {

    private static final Logger LOGGER =
        LoggerFactory.getLogger("FakePlayers");
    private static final FakePlayerManager INSTANCE = new FakePlayerManager();

    // ── 50 fixed fake player names ───────────────────────────────────
    private static final List<String> FIXED_NAMES = List.of(
        "Alice", "Bob", "Charlie", "Diana", "Edward",
        "Fiona", "George", "Hannah", "Ivan", "Julia",
        "Kevin", "Linda", "Michael", "Nancy", "Oliver",
        "Patricia", "Quentin", "Rachel", "Samuel", "Tina",
        "Ulysses", "Victoria", "Walter", "Xena", "Yuki",
        "Zack", "Amber", "Blake", "Chloe", "Derek",
        "Elena", "Felix", "Grace", "Henry", "Iris",
        "Jack", "Karen", "Louis", "Maria", "Nathan",
        "Olivia", "Peter", "Quinn", "Ryan", "Sophie",
        "Thomas", "Uma", "Vincent", "Wendy", "Xander"
    );

    // ── Structures ───────────────────────────────────────────────────

    /** Inactive player data: name and real UUID. */
    private record InactiveAccount(String name, UUID uuid) {}

    private final Set<UUID> realPlayers           = new HashSet<>();
    private final Map<String, FakePlayerInstance> fakePlayers = new LinkedHashMap<>();
    /** Fixed-name fakes currently online, in order. */
    private final List<String> fixedFakeOrder     = new ArrayList<>();
    /** Inactive-account fakes: uuid → instance. */
    private final Map<UUID, FakePlayerInstance> inactiveFakes = new HashMap<>();
    /** Pool of inactive accounts (populated at startup). */
    private final List<InactiveAccount> inactivePool = new ArrayList<>();

    private MinecraftServer server;
    private final ScheduledExecutorService scheduler =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "FakePlayers-Sync");
            t.setDaemon(true);
            return t;
        });
    private ScheduledFuture<?> pendingSync;
    private int inactivePoolIndex;
    private final Random random = new Random();

    private static final int SYNC_DELAY_SECONDS = 600; // 10 minutes

    private FakePlayerManager() {}

    public static FakePlayerManager getInstance() { return INSTANCE; }

    // ── Initialization / shutdown ────────────────────────────────────

    public void initialize(MinecraftServer server) {
        this.server = server;
        scanInactivePlayers();
    }

    public void shutdown() {
        scheduler.shutdownNow();
        List<String> names = new ArrayList<>(fakePlayers.keySet());
        for (String name : names) {
            removeFakePlayer(name);
        }
        realPlayers.clear();
        inactiveFakes.clear();
        inactivePool.clear();
        fixedFakeOrder.clear();
    }

    // ── Inactive player scan (via reflection — Arclight Bukkit API) ──

    private void scanInactivePlayers() {
        try {
            Class<?> bukkitClass = Class.forName("org.bukkit.Bukkit");
            java.lang.reflect.Method getOfflinePlayers =
                bukkitClass.getMethod("getOfflinePlayers");
            Object[] offline = (Object[]) getOfflinePlayers.invoke(null);

            long thirtyDaysAgo = System.currentTimeMillis()
                - (30L * 24 * 60 * 60 * 1000);

            for (Object p : offline) {
                java.lang.reflect.Method getLastPlayed =
                    p.getClass().getMethod("getLastPlayed");
                long lastPlayed = (long) getLastPlayed.invoke(p);
                if (lastPlayed > 0 && lastPlayed < thirtyDaysAgo) {
                    String pName = (String) p.getClass()
                        .getMethod("getName").invoke(p);
                    UUID pUuid = (UUID) p.getClass()
                        .getMethod("getUniqueId").invoke(p);
                    if (pName != null) {
                        inactivePool.add(new InactiveAccount(pName, pUuid));
                    }
                }
            }
            LOGGER.info("Found {} inactive accounts (30+ days)",
                inactivePool.size());
        } catch (ClassNotFoundException e) {
            LOGGER.info("Not running on Arclight — inactive-player "
                + "feature disabled");
        } catch (Exception e) {
            LOGGER.warn("Cannot scan offline players: {}", e.getMessage());
        }
    }

    // ── Event handlers ───────────────────────────────────────────────

    public void onRealPlayerJoin(ServerPlayer player) {
        UUID uuid = player.getUUID();

        // If this player was being used as an inactive fake, remove it
        FakePlayerInstance existing = inactiveFakes.remove(uuid);
        if (existing != null) {
            removeFakePlayer(existing.getName());
        }

        realPlayers.add(uuid);
        scheduleSync();
    }

    public void onRealPlayerLeave(ServerPlayer player) {
        realPlayers.remove(player.getUUID());
        scheduleSync();
    }

    // ── Scheduling (delayed) ─────────────────────────────────────────

    /**
     * Schedule a sync after a fixed 10-minute delay.
     * If a sync is already pending this is a no-op — all join/leave
     * events within the window are batched into one sync.
     */
    private void scheduleSync() {
        if (server == null) return;
        if (pendingSync != null && !pendingSync.isDone()) return;

        pendingSync = scheduler.schedule(() -> {
            if (server.isRunning()) {
                server.execute(() -> doSync());
            }
        }, SYNC_DELAY_SECONDS, TimeUnit.SECONDS);
    }

    // ── Core sync ────────────────────────────────────────────────────

    private void doSync() {
        if (server == null) return;

        int realCount       = realPlayers.size();
        int targetFakeCount = realCount * 2;
        int currentFakeCount = fakePlayers.size();

        if (currentFakeCount == targetFakeCount) return;

        // Build work list: removals first, then creations
        List<Runnable> work = new ArrayList<>();

        if (currentFakeCount > targetFakeCount) {
            int toRemove = currentFakeCount - targetFakeCount;
            List<String> namesToRemove = new ArrayList<>();
            // Prefer removing inactive fakes first
            for (String name : fakePlayers.keySet()) {
                if (namesToRemove.size() >= toRemove) break;
                if (!fixedFakeOrder.contains(name)) {
                    namesToRemove.add(name);
                }
            }
            for (String name : fakePlayers.keySet()) {
                if (namesToRemove.size() >= toRemove) break;
                if (!namesToRemove.contains(name)) {
                    namesToRemove.add(name);
                }
            }
            for (String name : namesToRemove) {
                work.add(() -> removeFakePlayer(name));
            }
        } else {
            int toCreate = targetFakeCount - currentFakeCount;
            for (int i = 0; i < toCreate; i++) {
                work.add(this::createNextFake);
            }
        }

        // Stagger execution with 5–30 sec gaps
        scheduleStaggered(work, 0);
    }

    private void scheduleStaggered(List<Runnable> work, int index) {
        if (index >= work.size()) return;
        if (!server.isRunning()) return;

        server.execute(work.get(index));

        // Random 5–30 seconds until the next one
        // Random gap — pick one of two ranges: 1–5 min or 6–10 min
        int gap = random.nextBoolean()
            ? 60 + random.nextInt(301)   // 1–5 minutes
            : 360 + random.nextInt(301); // 6–10 minutes
        scheduler.schedule(() -> {
            if (server.isRunning()) {
                scheduleStaggered(work, index + 1);
            }
        }, gap, TimeUnit.SECONDS);
    }

    // ── Create next fake ─────────────────────────────────────────────

    private void createNextFake() {
        // Determine whether we need a fixed-name fake or an inactive one.
        // Fixed fakes always fill first (up to 50).
        int fixedOnline = 0;
        for (String name : fixedFakeOrder) {
            if (fakePlayers.containsKey(name)) fixedOnline++;
        }

        if (fixedOnline < FIXED_NAMES.size()) {
            createFixedFake();
        } else {
            createInactiveFake();
        }
    }

    private void createFixedFake() {
        // Pick a random unused name from the pool
        List<String> available = new ArrayList<>(FIXED_NAMES);
        available.removeAll(fakePlayers.keySet());
        if (available.isEmpty()) return;

        String candidate = available.get(random.nextInt(available.size()));
        FakePlayerInstance instance =
            new FakePlayerInstance(server, candidate);
        fakePlayers.put(candidate, instance);
        fixedFakeOrder.add(candidate);
        instance.addToPlayerList(server);
    }

    private void createInactiveFake() {
        // Walk the inactive pool; skip names already in use
        int attempts = inactivePool.size();
        for (int i = 0; i < attempts; i++) {
            if (inactivePoolIndex >= inactivePool.size()) {
                inactivePoolIndex = 0;
            }
            InactiveAccount account = inactivePool.get(inactivePoolIndex++);
            if (!fakePlayers.containsKey(account.name())
                && !realPlayers.contains(account.uuid())) {
                FakePlayerInstance instance =
                    new FakePlayerInstance(
                        server, account.name(), account.uuid());
                fakePlayers.put(account.name(), instance);
                inactiveFakes.put(account.uuid(), instance);
                instance.addToPlayerList(server);
                return;
            }
        }
        // No inactive accounts available — fall back to a numbered fixed name
        for (int suffix = 1; suffix <= 999; suffix++) {
            String fallback = "Guest" + suffix;
            if (!fakePlayers.containsKey(fallback)) {
                FakePlayerInstance instance =
                    new FakePlayerInstance(server, fallback);
                fakePlayers.put(fallback, instance);
                instance.addToPlayerList(server);
                return;
            }
        }
    }

    // ── Remove ───────────────────────────────────────────────────────

    public void removeFakePlayer(String name) {
        FakePlayerInstance instance = fakePlayers.remove(name);
        if (instance != null) {
            instance.removeFromPlayerList(server);
            fixedFakeOrder.remove(name);
            inactiveFakes.remove(instance.getUuid());
        }
    }

    // ── Getters ──────────────────────────────────────────────────────

    public int getRealPlayerCount()   { return realPlayers.size(); }
    public int getFakePlayerCount()   { return fakePlayers.size(); }
    public Set<UUID> getRealPlayers() { return Collections.unmodifiableSet(realPlayers); }
}
