package dev.servercrown;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.OfflinePlayer;

/** %servercrown_prefix% и %servercrown_is_king% для сторонних чатов и табов. */
public final class CrownPlaceholders extends PlaceholderExpansion {
    private final CrownPlugin plugin;
    private final HolderService holders;

    public CrownPlaceholders(CrownPlugin plugin, HolderService holders) {
        this.plugin = plugin;
        this.holders = holders;
    }

    @Override public String getIdentifier() { return "servercrown"; }
    @Override public String getAuthor() { return "ServerCrown"; }
    @Override public String getVersion() { return "1.0.0"; }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        boolean king = player != null && holders.isKing(player.getUniqueId());
        return switch (params) {
            case "is_king" -> String.valueOf(king);
            case "prefix" -> king ? LegacyComponentSerializer.legacySection()
                    .serialize(plugin.text(plugin.getConfig().getString("crown.prefix", ""))) : "";
            default -> null;
        };
    }
}
