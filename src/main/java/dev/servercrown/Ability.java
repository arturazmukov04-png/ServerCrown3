package dev.servercrown;

import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Vector;

import java.util.*;

/** Активная способность «Гнев Владыки». */
public final class Ability implements Listener {
    private final CrownPlugin plugin;
    private final CrownManager crown;
    private final Map<UUID, Long> readyAt = new HashMap<>();
    private LivingEntity target; // цель, по которой сейчас наносится урон
    private boolean hit;

    public Ability(CrownPlugin plugin, CrownManager crown) {
        this.plugin = plugin;
        this.crown = crown;
    }

    private long cooldownMillis() {
        return plugin.getConfig().getLong("ability.cooldown-seconds", 60) * 1000;
    }

    private long secondsLeft(Player player) {
        long left = readyAt.getOrDefault(player.getUniqueId(), 0L) - System.currentTimeMillis();
        return left <= 0 ? 0 : (left + 999) / 1000;
    }

    @EventHandler(priority = EventPriority.HIGH) // клик по воздуху считается «отменённым», поэтому без ignoreCancelled
    public void onInteract(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        // Сундуки и прочие контейнеры открываются как обычно.
        if (event.getClickedBlock() != null && event.getClickedBlock().getState() instanceof InventoryHolder) return;
        shiftClick(event.getPlayer());
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        shiftClick(event.getPlayer());
    }

    private void shiftClick(Player player) {
        if (!plugin.getConfig().getBoolean("ability.shift-right-click", true)) return;
        if (!player.isSneaking() || !crown.wears(player)) return;
        // Один клик может прийти дважды (обе руки): не отвечаем «перезарядка» сразу после запуска.
        long sinceUse = cooldownMillis() - (readyAt.getOrDefault(player.getUniqueId(), 0L) - System.currentTimeMillis());
        if (secondsLeft(player) > 0 && sinceUse < 500) return;
        use(player);
    }

    public void use(Player player) {
        if (!player.hasPermission("servercrown.ability") || player.getGameMode() == GameMode.SPECTATOR
                || player.isDead()) return;
        if (!crown.wears(player)) {
            player.sendMessage(plugin.message("kit-not-wearing"));
            return;
        }
        long left = secondsLeft(player);
        if (left > 0) {
            player.sendActionBar(plugin.message("ability-cooldown", "seconds", left));
            return;
        }
        readyAt.put(player.getUniqueId(), System.currentTimeMillis() + cooldownMillis());

        var config = plugin.getConfig();
        double radius = config.getDouble("ability.radius", 6);
        double damage = config.getDouble("ability.damage", 6);
        double knockback = config.getDouble("ability.knockback", 1.4);
        int ticks = (int) (config.getDouble("ability.effect-seconds", 3) * 20);
        visuals(player, radius);

        for (Entity entity : player.getNearbyEntities(radius, radius, radius)) {
            if (!(entity instanceof LivingEntity victim) || !isEnemy(player, victim)) continue;
            if (victim.getLocation().distanceSquared(player.getLocation()) > radius * radius) continue;
            // Наносим урон от имени игрока: PvP-флаги и приваты смогут его отменить.
            target = victim;
            hit = false;
            victim.setNoDamageTicks(0);
            victim.damage(damage, player);
            target = null;
            if (!hit || victim.isDead()) continue;

            Vector away = victim.getLocation().toVector().subtract(player.getLocation().toVector()).setY(0);
            if (away.lengthSquared() < 0.01) away = player.getLocation().getDirection().setY(0);
            if (away.lengthSquared() < 0.01) away = new Vector(1, 0, 0);
            victim.setVelocity(away.normalize().multiply(knockback).setY(0.5));
            victim.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, ticks, 0));
            victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks,
                    config.getInt("ability.slowness-level", 2) - 1));
        }
    }

    /** Другие игроки и враждебные мобы, кроме союзников по команде scoreboard. */
    private boolean isEnemy(Player owner, LivingEntity victim) {
        if (victim instanceof Player other) {
            if (other.getGameMode() == GameMode.CREATIVE || other.getGameMode() == GameMode.SPECTATOR
                    || !owner.canSee(other)) return false;
        } else if (!(victim instanceof Enemy)) {
            return false;
        }
        Team team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(owner.getName());
        String entry = victim instanceof Player p ? p.getName() : victim.getUniqueId().toString();
        return team == null || !team.hasEntry(entry);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (event.getEntity().equals(target) && !event.isCancelled()) hit = true;
    }

    /** Гром, взрыв и расходящееся кольцо частиц. */
    private void visuals(Player player, double radius) {
        Location center = player.getLocation().add(0, 0.2, 0);
        World world = center.getWorld();
        world.playSound(center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.2f, 1f);
        world.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.8f);
        world.spawnParticle(Particle.EXPLOSION, center.clone().add(0, 0.8, 0), 3);
        new BukkitRunnable() {
            private int step = 1;

            @Override
            public void run() {
                double r = radius * step / 6.0;
                for (int i = 0; i < 48; i++) {
                    double a = Math.PI * 2 * i / 48;
                    world.spawnParticle(Particle.SOUL_FIRE_FLAME,
                            center.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r), 1, 0, 0, 0, 0);
                }
                if (++step > 6) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    /** Обратный отсчёт в ActionBar, пока корона на голове. */
    public void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Long ready = readyAt.get(player.getUniqueId());
            if (ready == null) continue;
            long left = secondsLeft(player);
            if (left == 0) {
                readyAt.remove(player.getUniqueId());
                if (crown.wears(player)) player.sendActionBar(plugin.message("ability-ready"));
            } else if (crown.wears(player) && plugin.getConfig().getBoolean("ability.show-countdown", true)) {
                player.sendActionBar(plugin.message("ability-cooldown", "seconds", left));
            }
        }
    }
}
