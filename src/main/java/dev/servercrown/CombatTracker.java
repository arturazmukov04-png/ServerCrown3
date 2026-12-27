package dev.servercrown;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Запоминает, кто сейчас в бою (для выпадения короны при выходе). */
public final class CombatTracker implements Listener {
    private final CrownPlugin plugin;
    private final Map<UUID, Long> until = new HashMap<>();

    public CombatTracker(CrownPlugin plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) {
            damager = shooter;
        }
        if (!(event.getEntity() instanceof Player victim) || damager.equals(victim)) return;
        if (damager instanceof Player attacker) {
            tag(victim);
            tag(attacker);
        } else if (plugin.getConfig().getBoolean("combat.include-mobs")) {
            tag(victim);
        }
    }

    private void tag(Player player) {
        until.put(player.getUniqueId(),
                System.currentTimeMillis() + plugin.getConfig().getLong("combat.tag-seconds", 15) * 1000);
    }

    public boolean inCombat(Player player) {
        return until.getOrDefault(player.getUniqueId(), 0L) > System.currentTimeMillis();
    }

    public void clear(Player player) { until.remove(player.getUniqueId()); }
}
