package dev.servercrown;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/** «Охота за Венецом»: расписание, анонс, алтарь, волны и босс. */
public final class EventManager implements Listener {
    private enum Phase { IDLE, SEARCHING, ANNOUNCED, ACTIVE }

    private final CrownPlugin plugin;
    private final CrownManager crown;
    private final NamespacedKey guardKey;
    private final Map<UUID, Map<?, ?>> guards = new HashMap<>(); // id -> настройки моба
    private final BossBar bar = BossBar.bossBar(net.kyori.adventure.text.Component.empty(),
            1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);

    private Phase phase = Phase.IDLE;
    private int session;          // отсекает колбэки отменённого запуска
    private Location center;
    private long spawnAt;
    private ZonedDateTime nextRun;
    private Altar altar;
    private int wave;             // сколько волн уже вышло
    private boolean bossSpawned;
    private UUID bossId;

    public EventManager(CrownPlugin plugin, CrownManager crown) {
        this.plugin = plugin;
        this.crown = crown;
        this.guardKey = new NamespacedKey(plugin, "guard");
        Bukkit.getScheduler().runTask(plugin, () -> Altar.restore(plugin)); // после загрузки миров
        nextRun = computeNextRun();
    }

    private ZonedDateTime computeNextRun() {
        if (!plugin.getConfig().getBoolean("event.schedule.enabled")) return null;
        try {
            ZonedDateTime now = ZonedDateTime.now(ZoneId.of(plugin.getConfig().getString("event.schedule.timezone", "UTC")));
            DayOfWeek day = DayOfWeek.valueOf(plugin.getConfig().getString("event.schedule.day", "SATURDAY").toUpperCase());
            LocalTime time = LocalTime.parse(plugin.getConfig().getString("event.schedule.time", "19:00"));
            ZonedDateTime next = now.with(TemporalAdjusters.nextOrSame(day)).with(time);
            return next.isAfter(now) ? next : next.plusWeeks(1);
        } catch (RuntimeException e) {
            plugin.getLogger().severe("Ошибка в event.schedule: " + e.getMessage());
            return null;
        }
    }

    private World world() {
        return Bukkit.getWorld(plugin.getConfig().getString("event.world", "world"));
    }

    /** @param now true: без ожидания 15 минут. */
    public boolean start(boolean now) {
        long delay = now ? 0 : plugin.getConfig().getLong("event.announce-minutes", 15) * 60_000L;
        return begin(System.currentTimeMillis() + delay);
    }

    private boolean begin(long at) {
        World world = world();
        if (phase != Phase.IDLE || world == null) return false;
        if (world.getDifficulty() == Difficulty.PEACEFUL) {
            plugin.broadcast("peaceful");
            return false;
        }
        phase = Phase.SEARCHING;
        spawnAt = at;
        search(world, ++session, 40);
        return true;
    }

    /** Ищет сухое твёрдое место внутри границы мира, не подвешивая сервер. */
    private void search(World world, int id, int attempts) {
        if (attempts <= 0) {
            phase = Phase.IDLE;
            plugin.broadcast("no-location");
            return;
        }
        var config = plugin.getConfig();
        WorldBorder border = world.getWorldBorder();
        double limit = border.getSize() / 2 - config.getDouble("event.location.border-margin", 32);
        double max = config.getDouble("event.location.max-radius", 3000);
        double min = Math.min(config.getDouble("event.location.min-radius", 200), Math.max(0, Math.min(max, limit) / 2));
        ThreadLocalRandom random = ThreadLocalRandom.current();
        double angle = random.nextDouble(Math.PI * 2);
        double radius = min + random.nextDouble() * Math.max(1, max - min);
        int x = (int) (config.getDouble("event.location.center-x") + Math.cos(angle) * radius);
        int z = (int) (config.getDouble("event.location.center-z") + Math.sin(angle) * radius);
        if (Math.abs(x - border.getCenter().getX()) > limit || Math.abs(z - border.getCenter().getZ()) > limit) {
            // Точка вне границы: берём случайную внутри неё.
            double half = Math.max(1, Math.min(limit, max));
            x = (int) (border.getCenter().getX() + random.nextDouble(-half, half));
            z = (int) (border.getCenter().getZ() + random.nextDouble(-half, half));
        }
        final int fx = x, fz = z;
        world.getChunkAtAsync(fx >> 4, fz >> 4).thenAccept(chunk -> {
            if (id != session || phase != Phase.SEARCHING) return;
            Block ground = world.getHighestBlockAt(fx, fz, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            // В Незере самый высокий блок это крыша, поэтому ивент рассчитан на верхний мир.
            if (!ground.getType().isSolid() || ground.getY() > world.getMaxHeight() - 10) {
                search(world, id, attempts - 1);
                return;
            }
            center = ground.getLocation().add(0, 1, 0);
            phase = Phase.ANNOUNCED;
            long minutes = Math.max(0, (spawnAt - System.currentTimeMillis() + 30_000) / 60_000);
            if (minutes > 0) {
                plugin.broadcast("announce", "minutes", minutes, "x", center.getBlockX(),
                        "y", center.getBlockY(), "z", center.getBlockZ());
            }
        });
    }

    public void tick() {
        if (nextRun != null && System.currentTimeMillis() >= nextRun.toInstant().toEpochMilli()
                - plugin.getConfig().getLong("event.announce-minutes", 15) * 60_000L) {
            if (phase == Phase.ACTIVE) stop(false); // прошлый ивент так и не прошли
            begin(nextRun.toInstant().toEpochMilli());
            nextRun = nextRun.plusWeeks(1);
        }
        if (phase == Phase.ANNOUNCED && System.currentTimeMillis() >= spawnAt) activate();
        else if (phase == Phase.ACTIVE && altar != null) guardTick();
    }

    private void activate() {
        phase = Phase.ACTIVE;
        crown.revoke(); // старая корона исчезает перед появлением новой
        wave = 0;
        bossSpawned = false;
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                center.getWorld().addPluginChunkTicket((center.getBlockX() >> 4) + x, (center.getBlockZ() >> 4) + z, plugin);
            }
        }
        altar = new Altar(plugin);
        altar.build(center);
        center.getWorld().strikeLightningEffect(center);
        plugin.broadcast("spawned");
    }

    private void guardTick() {
        // Мобы, пропавшие не от смерти (очистка и т.п.), создаются заново.
        for (UUID id : new ArrayList<>(guards.keySet())) {
            Entity entity = Bukkit.getEntity(id);
            if (entity == null || !entity.isValid()) {
                if (entity != null && entity.isDead()) continue;
                Map<?, ?> spec = guards.remove(id);
                UUID fresh = spawnGuard(spec);
                if (id.equals(bossId)) bossId = fresh;
            } else if (entity.getLocation().distanceSquared(center)
                    > Math.pow(plugin.getConfig().getDouble("event.leash-radius", 24), 2)) {
                entity.teleport(spawnPoint());
            }
        }
        double radius = plugin.getConfig().getDouble("event.activation-radius", 32);
        boolean playerNear = center.getWorld().getPlayers().stream().anyMatch(p ->
                p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE
                        ? p.getLocation().distanceSquared(center) <= radius * radius : false);
        updateBar();
        if (!guards.isEmpty() || !playerNear) return;

        List<Map<?, ?>> waves = plugin.getConfig().getMapList("event.waves");
        if (wave < waves.size()) {
            Map<?, ?> spec = waves.get(wave++);
            plugin.broadcast("wave", "number", wave, "total", waves.size());
            for (int i = 0; i < number(spec, "count", 5); i++) spawnGuard(spec);
        } else if (!bossSpawned) {
            bossSpawned = true;
            var section = plugin.getConfig().getConfigurationSection("event.boss");
            bossId = spawnGuard(section == null ? Map.of() : section.getValues(false));
            plugin.broadcast("boss-spawn");
        } else {
            release();
        }
    }

    private Location spawnPoint() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int x = center.getBlockX() + random.nextInt(-6, 7);
        int z = center.getBlockZ() + random.nextInt(-6, 7);
        Block ground = center.getWorld().getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        // На обрыве или у высокой стены ставим моба прямо на алтарь.
        if (Math.abs(ground.getY() + 1 - center.getBlockY()) > 5 || !ground.getType().isSolid()) {
            return center.clone().add(1.5, 0, 0.5);
        }
        return ground.getLocation().add(0.5, 1, 0.5);
    }

    private static double number(Map<?, ?> spec, String key, double fallback) {
        return spec.get(key) instanceof Number n ? n.doubleValue() : fallback;
    }

    private UUID spawnGuard(Map<?, ?> spec) {
        EntityType type;
        try {
            type = EntityType.valueOf(String.valueOf(spec.get("type")).toUpperCase());
        } catch (IllegalArgumentException e) {
            type = EntityType.ZOMBIE;
        }
        if (!type.isAlive() || !type.isSpawnable()) type = EntityType.ZOMBIE;
        LivingEntity mob = (LivingEntity) center.getWorld().spawnEntity(spawnPoint(), type);
        mob.getPersistentDataContainer().set(guardKey, org.bukkit.persistence.PersistentDataType.BOOLEAN, true);
        mob.setRemoveWhenFarAway(false);
        mob.setCanPickupItems(false);
        attribute(mob, Attribute.MAX_HEALTH, Math.min(1024, number(spec, "health", 20)));
        var maxHealth = mob.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null) mob.setHealth(maxHealth.getValue());
        attribute(mob, Attribute.ATTACK_DAMAGE, number(spec, "damage", -1));
        attribute(mob, Attribute.MOVEMENT_SPEED, number(spec, "speed", -1));
        attribute(mob, Attribute.SCALE, number(spec, "scale", -1));
        if (spec.get("name") != null) {
            mob.customName(plugin.text(String.valueOf(spec.get("name"))));
            mob.setCustomNameVisible(true);
        }
        Material weapon = Material.matchMaterial(String.valueOf(spec.get("weapon")));
        if (weapon != null && mob.getEquipment() != null) {
            mob.getEquipment().setItemInMainHand(new ItemStack(weapon));
        }
        guards.put(mob.getUniqueId(), spec);
        return mob.getUniqueId();
    }

    private void attribute(LivingEntity mob, Attribute attribute, double value) {
        var instance = mob.getAttribute(attribute);
        if (instance != null && value > 0) instance.setBaseValue(value);
    }

    private void updateBar() {
        if (bossId != null && Bukkit.getEntity(bossId) instanceof LivingEntity boss && !boss.isDead()) {
            var max = boss.getAttribute(Attribute.MAX_HEALTH);
            bar.name(plugin.text(plugin.getConfig().getString("event.boss.name", "")));
            bar.progress((float) Math.max(0, Math.min(1, boss.getHealth() / (max == null ? 20 : max.getValue()))));
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.getWorld().equals(center.getWorld()) && p.getLocation().distanceSquared(center) < 2500) {
                    p.showBossBar(bar);
                } else {
                    p.hideBossBar(bar);
                }
            }
        } else {
            hideBar();
        }
    }

    private void hideBar() {
        Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(bar));
    }

    /** Победа: корона падает у алтаря, алтарь позже убирается. */
    private void release() {
        altar.removeDisplay();
        hideBar();
        crown.spawnNew(center.clone().add(0.5, 1.2, 0.5));
        plugin.broadcast("released");
        Altar finished = altar;
        altar = null; // остаёмся в ACTIVE, пока алтарь не убран
        int id = session;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (id == session && finished != null) cleanup();
        }, plugin.getConfig().getLong("event.altar.restore-seconds", 60) * 20L);
    }

    private void cleanup() {
        for (UUID id : new ArrayList<>(guards.keySet())) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null) entity.remove();
        }
        guards.clear();
        bossId = null;
        hideBar();
        if (altar != null) altar.removeDisplay();
        altar = null;
        Altar.restore(plugin);
        if (center != null) center.getWorld().removePluginChunkTickets(plugin);
        phase = Phase.IDLE;
        session++;
    }

    public void stop(boolean announce) {
        if (phase == Phase.IDLE) return;
        cleanup();
        if (announce) plugin.broadcast("stopped");
    }

    public void shutdown() {
        if (phase != Phase.IDLE) cleanup();
    }

    public String status() {
        return "Фаза: " + phase + (nextRun == null ? ", расписание выключено" : ", следующий запуск: " + nextRun);
    }

    private boolean isGuard(Entity entity) {
        return entity.getPersistentDataContainer().has(guardKey);
    }

    @EventHandler
    public void onGuardDeath(EntityDeathEvent event) {
        if (!isGuard(event.getEntity())) return;
        guards.remove(event.getEntity().getUniqueId());
        event.getDrops().clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onTransform(EntityTransformEvent event) {
        if (isGuard(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSunburn(EntityCombustEvent event) {
        if (isGuard(event.getEntity()) && !(event instanceof EntityCombustByEntityEvent)
                && !(event instanceof EntityCombustByBlockEvent)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent event) { // остатки после аварийного выключения
        for (Entity entity : event.getEntities()) {
            if (isGuard(entity) && !guards.containsKey(entity.getUniqueId())) entity.remove();
        }
    }

    private boolean isAltar(Block block) {
        return altar != null && altar.contains(block);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (isAltar(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::isAltar);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::isAltar);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (event.getBlocks().stream().anyMatch(this::isAltar)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (event.getBlocks().stream().anyMatch(this::isAltar)) event.setCancelled(true);
    }
}
