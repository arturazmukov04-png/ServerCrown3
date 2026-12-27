package dev.servercrown;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;

public final class Commands implements TabExecutor {
    private final CrownPlugin plugin;
    private final CrownManager crown;
    private final EventManager event;
    private final Ability ability;

    public Commands(CrownPlugin plugin, CrownManager crown, EventManager event, Ability ability) {
        this.ability = ability;
        this.plugin = plugin;
        this.crown = crown;
        this.event = event;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase() : "";
        switch (command.getName()) {
            case "crownkit" -> kit(sender);
            case "crownability" -> {
                if (sender instanceof Player player) ability.use(player);
            }
            case "crownevent" -> {
                switch (sub) {
                    case "start" -> {
                        boolean now = args.length > 1 && args[1].equalsIgnoreCase("now");
                        sender.sendMessage(event.start(now) ? "Ивент запущен." : "Ивент уже идёт или мир не найден.");
                    }
                    case "stop" -> { event.stop(true); sender.sendMessage("Ивент остановлен."); }
                    case "status" -> sender.sendMessage(event.status());
                    default -> { return false; }
                }
            }
            case "crown" -> {
                switch (sub) {
                    case "info" -> sender.sendMessage("Корона: " + crown.describe());
                    case "remove" -> { crown.revoke(); sender.sendMessage("Корона удалена."); }
                    case "give" -> {
                        Player target = args.length > 1 ? Bukkit.getPlayerExact(args[1]) : null;
                        if (target == null) sender.sendMessage("Игрок не найден.");
                        else { crown.give(target); sender.sendMessage("Корона выдана."); }
                    }
                    default -> { return false; }
                }
            }
            default -> { return false; }
        }
        return true;
    }

    private void kit(CommandSender sender) {
        if (!(sender instanceof Player player) || !player.hasPermission("servercrown.kit")
                || !crown.wears(player)) {
            sender.sendMessage(plugin.message("kit-not-wearing"));
            return;
        }
        String path = "kit." + (plugin.getConfig().getBoolean("kit.global-cooldown")
                ? "global" : player.getUniqueId().toString());
        long cooldown = plugin.getConfig().getLong("kit.cooldown-hours", 24) * 3_600_000L;
        long left = plugin.data().getLong(path) + cooldown - System.currentTimeMillis();
        if (left > 0) {
            long minutes = (left + 59_999) / 60_000;
            player.sendMessage(plugin.message("kit-cooldown", "time", minutes / 60 + " ч " + minutes % 60 + " мин"));
            return;
        }
        for (String line : plugin.getConfig().getStringList("kit.items")) {
            String[] parts = line.trim().split("\\s+");
            Material material = Material.matchMaterial(parts[0]);
            int amount = 1;
            try {
                if (parts.length > 1) amount = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) { }
            if (material == null || !material.isItem() || amount < 1) {
                plugin.getLogger().warning("Неверный предмет в kit.items: " + line);
                continue;
            }
            player.getInventory().addItem(new ItemStack(material, amount)).values()
                    .forEach(rest -> player.getWorld().dropItem(player.getLocation(), rest));
        }
        plugin.data().set(path, System.currentTimeMillis());
        plugin.saveData();
        player.sendMessage(plugin.message("kit-given"));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && command.getName().equals("crownevent")) return List.of("start", "stop", "status");
        if (args.length == 1 && command.getName().equals("crown")) return List.of("info", "give", "remove");
        if (args.length == 2 && args[0].equalsIgnoreCase("start")) return List.of("now");
        return args.length == 2 && args[0].equalsIgnoreCase("give") ? null : List.of();
    }
}
