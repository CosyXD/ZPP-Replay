package dev.nandi0813.zppreplay.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.profile.PlayerProfile;
import dev.nandi0813.api.Enum.MatchType;
import dev.nandi0813.api.Interface.Match;
import dev.nandi0813.zppreplay.format.ReplayFormat;
import dev.nandi0813.zppreplay.format.ReplayReader;
import dev.nandi0813.zppreplay.format.ReplayReader.Rec;
import dev.nandi0813.zppreplay.storage.ReplayStore;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.event.block.FluidLevelChangeEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayBugsTest {

    @TempDir Path temp;

    @Test
    void classifiesEveryMeleeHitSound() {
        assertEquals(ReplayFormat.EFFECT_ATTACK_SWEEP, Recording.classifyAttack(true, false, 1.0f, false));
        assertEquals(ReplayFormat.EFFECT_ATTACK_CRIT, Recording.classifyAttack(false, true, 1.0f, false));
        assertEquals(ReplayFormat.EFFECT_ATTACK_KNOCKBACK, Recording.classifyAttack(false, false, 1.0f, true));
        assertEquals(ReplayFormat.EFFECT_ATTACK_STRONG, Recording.classifyAttack(false, false, 1.0f, false));
        assertEquals(ReplayFormat.EFFECT_ATTACK_WEAK, Recording.classifyAttack(false, false, 0.5f, true));
        assertEquals(ReplayFormat.EFFECT_ATTACK_WEAK, Recording.classifyAttack(false, false, 0.9f, false));
    }

    @Test
    void bucketFillAndFluidLevelChangeRecordWaterRemoval() throws Exception {
        Map<String, String> blocks = new HashMap<>();
        blocks.put("5,5,5", "minecraft:water[level=0]");
        blocks.put("6,5,5", "minecraft:water[level=1]");

        World world = proxy(World.class, (method, args) -> {
            if ("getBlockAt".equals(method.getName()) && args.length == 3) {
                String key = args[0] + "," + args[1] + "," + args[2];
                return blockAt(null, (int) args[0], (int) args[1], (int) args[2], blocks.getOrDefault(key, "minecraft:air"));
            }
            return defaultValue(method.getReturnType());
        });
        Match match = match(world, List.of());

        withServerTick(10, () -> {
            ReplayStore store = new ReplayStore(temp, Logger.getAnonymousLogger(),
                    RecordProfiler.create(Logger.getAnonymousLogger(), true));
            try {
                RecordingManager manager = new RecordingManager(null, null, store,
                        RecordProfiler.create(Logger.getAnonymousLogger(), true));
                Recording recording = new Recording(match, 10, 1000, Map.of(UUID.randomUUID(), 1));
                recordings(manager).put(match, recording);

                Block source = blockAt(world, 5, 5, 5, "minecraft:water[level=0]");
                Block flowing = blockAt(world, 6, 5, 5, "minecraft:water[level=1]");
                Player actor = player(UUID.randomUUID(), "Steve", 5, 5, 5, () -> 1f, () -> false);

                // Place water -> tick 11 writes water
                manager.onBucketEmpty(new PlayerBucketEmptyEvent(actor, source, source, BlockFace.UP, Material.WATER_BUCKET, null));
                recording.tick(11);

                // Scoop water back up + flowing water drains -> tick 12 writes air for both
                blocks.put("5,5,5", "minecraft:air");
                blocks.put("6,5,5", "minecraft:air");
                manager.onBucketFill(new PlayerBucketFillEvent(actor, source, source, BlockFace.UP, Material.BUCKET, null));
                manager.onFluidLevelChange(new FluidLevelChangeEvent(flowing, blockData("minecraft:air")));
                recording.finish(12, store);
            } finally {
                store.close();
            }
        });

        ReplayReader.Replay replay = readOnlyReplay();
        Map<Integer, String> palette = new HashMap<>();
        Map<String, String> lastState = new HashMap<>();
        for (Rec rec : replay.records()) {
            if (rec instanceof Rec.Palette p) palette.put(p.index(), p.blockData());
            if (rec instanceof Rec.Block b) lastState.put(b.x() + "," + b.y() + "," + b.z(), palette.get(b.palette()));
        }
        assertEquals("minecraft:air", lastState.get("5,5,5"));
        assertEquals("minecraft:air", lastState.get("6,5,5"));
    }

    @Test
    void preAttackStateSurvivesCooldownResetForSprintAndCritSounds() throws Exception {
        World world = proxy(World.class, (method, args) -> defaultValue(method.getReturnType()));
        AtomicReference<Float> attackerCooldown = new AtomicReference<>(1.0f);
        AtomicBoolean attackerSprinting = new AtomicBoolean(true);
        Player attacker = player(UUID.randomUUID(), "Attacker", 2, 5, 2, attackerCooldown::get, attackerSprinting::get);
        Player victim = player(UUID.randomUUID(), "Victim", 4, 5, 2, () -> 1.0f, () -> false);
        Match match = match(world, List.of(attacker, victim));

        withServerTick(20, () -> {
            ReplayStore store = new ReplayStore(temp, Logger.getAnonymousLogger(),
                    RecordProfiler.create(Logger.getAnonymousLogger(), true));
            try {
                RecordingManager manager = new RecordingManager(null, null, store,
                        RecordProfiler.create(Logger.getAnonymousLogger(), true));
                Recording recording = new Recording(match, 20, 1000, Map.of(attacker.getUniqueId(), 1));
                recordings(manager).put(match, recording);
                recording.tick(20); // discover actors

                // 1. Sprint hit: pre-attack sees cooldown=1.0 & sprinting=true, then Paper resets cooldown to 0 before damage event.
                manager.onPreAttack(new PrePlayerAttackEntityEvent(attacker, victim, true));
                attackerCooldown.set(0.0f);
                attackerSprinting.set(false);
                manager.onDamage(damageEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 5.0, false));

                // 2. Crit hit: isCritical() is true on EntityDamageByEntityEvent.
                attackerCooldown.set(1.0f);
                attackerSprinting.set(false);
                manager.onPreAttack(new PrePlayerAttackEntityEvent(attacker, victim, true));
                attackerCooldown.set(0.0f);
                manager.onDamage(damageEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 7.5, true));

                // 3. Weak hit: pre-attack sees cooldown=0.4.
                attackerCooldown.set(0.4f);
                manager.onPreAttack(new PrePlayerAttackEntityEvent(attacker, victim, true));
                attackerCooldown.set(0.0f);
                manager.onDamage(damageEvent(attacker, victim, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2.0, false));

                recording.finish(21, store);
            } finally {
                store.close();
            }
        });

        ReplayReader.Replay replay = readOnlyReplay();
        List<Integer> effectKinds = replay.records().stream()
                .filter(Rec.Effect.class::isInstance)
                .map(rec -> ((Rec.Effect) rec).kind())
                .toList();
        assertEquals(List.of(
                ReplayFormat.EFFECT_ATTACK_KNOCKBACK,
                ReplayFormat.EFFECT_ATTACK_CRIT,
                ReplayFormat.EFFECT_ATTACK_WEAK), effectKinds);
    }

    @SuppressWarnings("deprecation")
    private static EntityDamageByEntityEvent damageEvent(Player attacker, Player victim,
                                                         EntityDamageEvent.DamageCause cause, double damage,
                                                         boolean critical) {
        DamageSource source = proxy(DamageSource.class, (method, args) -> defaultValue(method.getReturnType()));
        EnumMap<EntityDamageEvent.DamageModifier, Double> modifiers = new EnumMap<>(EntityDamageEvent.DamageModifier.class);
        modifiers.put(EntityDamageEvent.DamageModifier.BASE, damage);
        EnumMap<EntityDamageEvent.DamageModifier, com.google.common.base.Function<? super Double, Double>> funcs =
                new EnumMap<>(EntityDamageEvent.DamageModifier.class);
        funcs.put(EntityDamageEvent.DamageModifier.BASE, d -> 0.0);
        return new EntityDamageByEntityEvent(attacker, victim, cause, source, modifiers, funcs, critical);
    }

    private ReplayReader.Replay readOnlyReplay() throws Exception {
        Path folder = temp.resolve("replays");
        List<Path> files;
        try (var paths = Files.list(folder)) {
            files = paths.filter(path -> path.toString().endsWith(".zrp")).toList();
        }
        assertEquals(1, files.size());
        return ReplayReader.read(Files.readAllBytes(files.getFirst()));
    }

    @SuppressWarnings("unchecked")
    private static Map<Match, Recording> recordings(RecordingManager manager) throws Exception {
        Field field = RecordingManager.class.getDeclaredField("recordings");
        field.setAccessible(true);
        return (Map<Match, Recording>) field.get(manager);
    }

    private static Block blockAt(World world, int x, int y, int z, String state) {
        BlockData data = blockData(state);
        return proxy(Block.class, (method, args) -> switch (method.getName()) {
            case "getWorld" -> world;
            case "getX" -> x;
            case "getY" -> y;
            case "getZ" -> z;
            case "getBlockData" -> data;
            case "getRelative" -> {
                BlockFace face = (BlockFace) args[0];
                yield blockAt(world, x + face.getModX(), y + face.getModY(), z + face.getModZ(), "minecraft:air");
            }
            default -> defaultValue(method.getReturnType());
        });
    }

    private static BlockData blockData(String state) {
        return proxy(BlockData.class, (method, args) -> switch (method.getName()) {
            case "getAsString" -> state;
            default -> defaultValue(method.getReturnType());
        });
    }

    private static Player player(UUID id, String name, double x, double y, double z,
                                 java.util.function.Supplier<Float> cooldown,
                                 java.util.function.BooleanSupplier sprinting) {
        PlayerProfile profile = proxy(PlayerProfile.class, (method, args) -> switch (method.getName()) {
            case "getProperties" -> Set.of();
            default -> defaultValue(method.getReturnType());
        });
        PlayerInventory inventory = proxy(PlayerInventory.class, (method, args) -> defaultValue(method.getReturnType()));
        return proxy(Player.class, (method, args) -> switch (method.getName()) {
            case "getUniqueId" -> id;
            case "getName" -> name;
            case "getPlayerProfile" -> profile;
            case "getInventory" -> inventory;
            case "isValid" -> true;
            case "getX" -> x;
            case "getY" -> y;
            case "getZ" -> z;
            case "getPose" -> Pose.STANDING;
            case "getAttackCooldown" -> cooldown.get();
            case "isSprinting" -> sprinting.getAsBoolean();
            default -> defaultValue(method.getReturnType());
        });
    }

    private static Match match(World world, List<Player> players) {
        return proxy(Match.class, (method, args) -> switch (method.getName()) {
            case "getArenaWorld" -> world;
            case "getArenaBounds" -> new BoundingBox(0, 0, 0, 20, 20, 20);
            case "isBuildArena" -> true;
            case "getMatchId" -> "m1";
            case "getLadderName" -> "classic";
            case "getMatchType" -> MatchType.DUEL;
            case "getOriginalArenaName" -> "arena";
            case "getArenaName" -> "arena";
            case "getPlayers" -> players;
            case "getBotBodies", "getSpectators" -> List.of();
            default -> defaultValue(method.getReturnType());
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, Invocation invocation) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return switch (method.getName()) {
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> type.getSimpleName() + " proxy";
                default -> null;
            };
            return invocation.call(method, args);
        });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == float.class) return 0f;
        if (type == double.class) return 0.0;
        if (type == long.class) return 0L;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        return 0;
    }

    private static void withServerTick(int tick, ThrowingRunnable action) throws Exception {
        Field field = Bukkit.class.getDeclaredField("server");
        field.setAccessible(true);
        Object previous = field.get(null);
        Server server = proxy(Server.class, (method, args) ->
                "getCurrentTick".equals(method.getName()) ? tick : defaultValue(method.getReturnType()));
        field.set(null, server);
        try {
            action.run();
        } finally {
            field.set(null, previous);
        }
    }

    @FunctionalInterface
    private interface Invocation {
        Object call(java.lang.reflect.Method method, Object[] args) throws Throwable;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
