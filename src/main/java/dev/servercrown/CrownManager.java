package dev.servercrown;

import org.bukkit.*;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.UUID;

/**
 * Единственный источник правды о короне. Настоящая корона несёт в PDC текущий «серийный номер».
 * Смена номера мгновенно аннулирует все старые экземпляры, где бы они ни лежали
 * (у офлайн-игрока, в незагруженном чанке): они удаляются при первом же обнаружении.
 */
public final class CrownManager implements Listener {
    private final CrownPlugin plugin;
    private final NamespacedKey key;
    private String serial;
    private UUID groundItem;

    public CrownManager(CrownPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "crown");
        this.serial = plugin.data().getString("crown.serial", "");
    }

    public boolean isCrown(ItemStack stack) {
        return stack != null && !stack.getType().isAir() && stack.hasItemMeta()
                && stack.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.STRING);
    }

    private boolean isCurrent(ItemStack stack) {
        return isCrown(stack) && serial.equals(stack.getItemMeta()
                .getPersistentDataContainer().get(key, PersistentDataType.STRING));
    }

    private ItemStack createItem() {
        ItemStack stack = new ItemStack(Material.GOLDEN_HELMET);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(plugin.text("<!italic>" + plugin.getConfig().getString("crown.name")));
        meta.lore(plugin.getConfig().getStringList("crown.lore").stream()
                .map(line -> plugin.text("<!italic>" + line)).toList());
        meta.setUnbreakable(true);
        meta.setEnchantmentGlintOverride(true);
        meta.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, serial);
        stack.setItemMeta(meta);
        return stack;
    }

    /** Аннулирует существующую корону и удаляет все доступные её копии. */
    public void revoke() {
        serial = UUID.randomUUID().toString();
        groundItem = null;
        plugin.data().set("crown.serial", serial);
        plugin.saveData();
        Bukkit.getOnlinePlayers().forEach(this::sanitize);
        for (World world : Bukkit.getWorlds()) {
            for (Item item : world.getEntitiesByClass(Item.class)) {
                if (isCrown(item.getItemStack())) item.remove();
            }
        }
    }

    public void spawnNew(Location location) {
        revoke();
        drop(location, createItem());
    }

    public void give(Player player) {
        revoke();
        if (!player.getInventory().addItem(createItem()).isEmpty()) drop(player.getLocation(), createItem());
    }

    /** Выбрасывает корону защищённым предметом (защита накладывается в onSpawn). */
    public void drop(Location location, ItemStack stack) {
        Location safe = location.clone();
        World world = safe.getWorld();
        if (safe.getY() < world.getMinHeight() + 1) safe = world.getSpawnLocation().add(0, 1, 0);
        world.dropItem(safe, stack, item -> item.setVelocity(new org.bukkit.util.Vector(0, 0.2, 0)));
    }

    /**
     * Вынимает действующую корону из всех слотов игрока, включая курсор и сетку крафта.
     * Возвращает null, если короны у игрока нет.
     */
    public ItemStack take(Player player) {
        ItemStack found = null;
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (isCurrent(stack)) {
                found = stack.clone();
                inventory.setItem(slot, null);
            }
        }
        if (isCurrent(player.getItemOnCursor())) {
            found = player.getItemOnCursor().clone();
            player.setItemOnCursor(null);
        }
        Inventory top = player.getOpenInventory().getTopInventory();
        if (top.getType() == InventoryType.CRAFTING) {
            for (int slot = 0; slot < top.getSize(); slot++) {
                if (isCurrent(top.getItem(slot))) {
                    found = top.getItem(slot).clone();
                    top.setItem(slot, null);
                }
            }
        }
        if (found != null) found.setAmount(1);
        return found;
    }

    public boolean carries(Player player) {
        for (ItemStack stack : player.getInventory().getContents()) {
            if (isCurrent(stack)) return true;
        }
        return isCurrent(player.getItemOnCursor());
    }

    public boolean wears(Player player) {
        return isCurrent(player.getInventory().getHelmet());
    }

    /** Удаляет поддельные и устаревшие копии, оставляя максимум одну действующую. */
    public void sanitize(Player player) {
        var inventory = player.getInventory();
        boolean kept = false;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!isCrown(stack)) continue;
            if (!isCurrent(stack) || kept) inventory.setItem(slot, null);
            else {
                kept = true;
                if (stack.getAmount() > 1) { stack.setAmount(1); inventory.setItem(slot, stack); }
            }
        }
        ItemStack cursor = player.getItemOnCursor();
        if (isCrown(cursor) && (!isCurrent(cursor) || kept)) player.setItemOnCursor(null);
    }

    /** Убирает корону из чужого хранилища (например, если её туда положил другой плагин). */
    public void evict(Inventory inventory, Location dropAt) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!isCrown(stack)) continue;
            inventory.setItem(slot, null);
            if (isCurrent(stack)) drop(dropAt, stack);
        }
    }

    public void tick() {
        Bukkit.getOnlinePlayers().forEach(this::sanitize);
        if (groundItem != null && Bukkit.getEntity(groundItem) instanceof Item item) {
            // Если корона утонула в лаве, поднимаем на поверхность, чтобы её можно было забрать.
            Location location = item.getLocation();
            if (location.getBlock().getType() == Material.LAVA) {
                while (location.getBlock().getType() == Material.LAVA) location.add(0, 1, 0);
                item.setGravity(false);
                item.setVelocity(new org.bukkit.util.Vector());
                item.teleport(location);
            }
        }
    }

    public String describe() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (carries(player)) return "у игрока " + player.getName();
        }
        if (groundItem != null && Bukkit.getEntity(groundItem) instanceof Item item) {
            Location l = item.getLocation();
            return "на земле: " + l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ();
        }
        return "неизвестно (у офлайн-игрока, в незагруженном чанке или ещё не создана)";
    }

    private void protect(Item item) {
        if (!isCurrent(item.getItemStack())) { item.remove(); return; }
        item.setInvulnerable(true);
        item.setUnlimitedLifetime(true);
        item.setPersistent(true);
        item.setCanMobPickup(false);
        item.setGlowing(true);
        groundItem = item.getUniqueId();
    }

    @EventHandler
    public void onSpawn(ItemSpawnEvent event) {
        if (isCrown(event.getEntity().getItemStack())) protect(event.getEntity());
    }

    @EventHandler
    public void onLoad(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Item item && isCrown(item.getItemStack())) protect(item);
        }
    }

    /** Страховка от /kill, плагинов очистки дропа и пустоты: корона восстанавливается. */
    @EventHandler
    public void onRemove(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof Item item) || !isCurrent(item.getItemStack()) || !plugin.isEnabled()) return;
        switch (event.getCause()) {
            case DEATH, DESPAWN, DISCARD, EXPLODE, OUT_OF_WORLD, PLUGIN -> {
                ItemStack stack = item.getItemStack().clone();
                stack.setAmount(1);
                Location location = item.getLocation();
                String removedSerial = serial;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (serial.equals(removedSerial)
                            && Bukkit.getOnlinePlayers().stream().noneMatch(this::carries)) {
                        drop(location, stack);
                    }
                });
            }
            default -> { }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        sanitize(event.getPlayer());
    }
}
