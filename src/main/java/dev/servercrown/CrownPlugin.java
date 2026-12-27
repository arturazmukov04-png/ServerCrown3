package dev.servercrown;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;

/** Точка входа: конфиг, data.yml, регистрация слушателей и команд. */
public final class CrownPlugin extends JavaPlugin {
    private File dataFile;
    private YamlConfiguration data;
    private CrownManager crown;
    private EventManager event;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);

        crown = new CrownManager(this);
        CombatTracker combat = new CombatTracker(this);
        HolderService holders = new HolderService(this, crown);
        event = new EventManager(this, crown);
        Ability ability = new Ability(this, crown);

        for (var listener : new org.bukkit.event.Listener[]{
                crown, combat, holders, event, ability, new ProtectionListener(this, crown, combat)}) {
            getServer().getPluginManager().registerEvents(listener, this);
        }
        Commands commands = new Commands(this, crown, event, ability);
        for (String name : new String[]{"crownkit", "crownability", "crownevent", "crown"}) {
            var command = getCommand(name);
            command.setExecutor(commands);
            command.setTabCompleter(commands);
        }
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new CrownPlaceholders(this, holders).register();
        }
        // Раз в полсекунды: эффекты и контроль уникальности; раз в секунду: ивент.
        Bukkit.getScheduler().runTaskTimer(this, () -> { crown.tick(); holders.tick(); ability.tick(); }, 10L, 10L);
        Bukkit.getScheduler().runTaskTimer(this, event::tick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        if (event != null) event.shutdown();
        if (data != null) saveData();
    }

    public YamlConfiguration data() { return data; }

    public void saveData() {
        try {
            data.save(dataFile);
        } catch (IOException e) {
            getLogger().severe("Не удалось сохранить data.yml: " + e.getMessage());
        }
    }

    public Component text(String raw, TagResolver... resolvers) {
        return MiniMessage.miniMessage().deserialize(raw, resolvers);
    }

    /** Сообщение из config.yml; пары «ключ, значение» заменяют теги вида <ключ>. */
    public Component message(String key, Object... pairs) {
        TagResolver[] resolvers = new TagResolver[pairs.length / 2];
        for (int i = 0; i < resolvers.length; i++) {
            resolvers[i] = Placeholder.unparsed(String.valueOf(pairs[i * 2]), String.valueOf(pairs[i * 2 + 1]));
        }
        return text(getConfig().getString("messages." + key, key), Arrays.copyOf(resolvers, resolvers.length));
    }

    public void broadcast(String key, Object... pairs) {
        Bukkit.getServer().sendMessage(message(key, pairs));
    }
}
