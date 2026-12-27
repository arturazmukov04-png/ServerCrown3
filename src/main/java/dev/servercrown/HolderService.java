package dev.servercrown;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Эффекты владельца и префикс в чате и табе. */
public final class HolderService implements Listener {
    private final CrownPlugin plugin;
    private final CrownManager crown;
    // Чат асинхронный, поэтому читает готовый потокобезопасный набор, а не инвентарь.
    private final Set<UUID> kings = ConcurrentHashMap.newKeySet();

    public HolderService(CrownPlugin plugin, CrownManager crown) {
        this.plugin = plugin;
        this.crown = crown;
    }

    public boolean isKing(UUID id) { return kings.contains(id); }

    public void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (crown.carries(player)) give(player, PotionEffectType.GLOWING);
            if (crown.wears(player)) {
                give(player, PotionEffectType.STRENGTH);
                give(player, PotionEffectType.SPEED);
                if (kings.add(player.getUniqueId())) {
                    player.playerListName(prefix().append(Component.text(player.getName())));
                }
            } else if (kings.remove(player.getUniqueId())) {
                player.playerListName(null);
            }
        }
    }

    // Короткая длительность: после снятия эффект сам пропадает за пару секунд, чужие зелья не трогаем.
    private void give(Player player, PotionEffectType type) {
        player.addPotionEffect(new PotionEffect(type, 40, 0, true, false, true));
    }

    private Component prefix() {
        return plugin.text(plugin.getConfig().getString("crown.prefix", ""));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!isKing(event.getPlayer().getUniqueId())) return;
        ChatRenderer previous = event.renderer();
        Component prefix = prefix();
        event.renderer((source, name, message, viewer) ->
                previous.render(source, prefix.append(name), message, viewer));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        kings.remove(event.getPlayer().getUniqueId());
    }
}
