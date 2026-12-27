package dev.servercrown;

import org.bukkit.Material;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;

/** Запреты на хранение и уничтожение, выпадение при смерти и выходе из боя. */
public final class ProtectionListener implements Listener {
    private final CrownPlugin plugin;
    private final CrownManager crown;
    private final CombatTracker combat;

    public ProtectionListener(CrownPlugin plugin, CrownManager crown, CombatTracker combat) {
        this.plugin = plugin;
        this.crown = crown;
        this.combat = combat;
    }

    private void deny(org.bukkit.event.Cancellable event, HumanEntity who) {
        event.setCancelled(true);
        who.sendActionBar(plugin.message("cannot-store"));
    }

    private static boolean isBundle(ItemStack stack) {
        return stack != null && stack.getType().name().endsWith("BUNDLE");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        Player player = (Player) event.getWhoClicked();
        ItemStack current = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        ItemStack swapped = null;
        if (event.getHotbarButton() >= 0) swapped = player.getInventory().getItem(event.getHotbarButton());
        if (event.getClick() == ClickType.SWAP_OFFHAND) swapped = player.getInventory().getItemInOffHand();

        boolean involved = crown.isCrown(current) || crown.isCrown(cursor) || crown.isCrown(swapped);
        if (!involved) return;
        // Открыт любой контейнер (сундук, эндер-сундук, шалкер, печь, наковальня...): корону не трогаем.
        InventoryType top = event.getView().getTopInventory().getType();
        boolean external = top != InventoryType.CRAFTING && top != InventoryType.CREATIVE;
        boolean bundle = isBundle(current) || isBundle(cursor) || isBundle(swapped);
        if (external || bundle) deny(event, player);
    }

    /** Креатив присылает предметы от клиента: запрещаем любые операции с короной, чтобы не копировать. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onCreative(InventoryCreativeEvent event) {
        if (crown.isCrown(event.getCursor()) || crown.isCrown(event.getCurrentItem())) {
            deny(event, event.getWhoClicked());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        if (!crown.isCrown(event.getOldCursor())) return;
        int topSize = event.getView().getTopInventory().getSize();
        boolean external = event.getView().getTopInventory().getType() != InventoryType.CRAFTING;
        if (external && event.getRawSlots().stream().anyMatch(slot -> slot < topSize)) {
            deny(event, event.getWhoClicked());
        }
    }

    /** Нельзя «починить» корону с другим шлемом и тем самым уничтожить её. */
    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        for (ItemStack stack : event.getInventory().getMatrix()) {
            if (crown.isCrown(stack)) { event.getInventory().setResult(null); return; }
        }
    }

    @EventHandler
    public void onOpen(InventoryOpenEvent event) {
        var inventory = event.getInventory();
        if (inventory.getType() != InventoryType.ENDER_CHEST && inventory.getHolder() instanceof Player) return;
        crown.evict(inventory, event.getPlayer().getLocation());
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopper(InventoryPickupItemEvent event) {
        if (crown.isCrown(event.getItem().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (!crown.isCrown(event.getItem().getItemStack())) return;
        if (event.getEntity() instanceof Player player) {
            plugin.broadcast("picked-up", "player", player.getName());
        } else {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Item item && crown.isCrown(item.getItemStack())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent event) {
        if (event.getEntity() instanceof Item item && crown.isCrown(item.getItemStack())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDespawn(ItemDespawnEvent event) {
        if (crown.isCrown(event.getEntity().getItemStack())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPortal(EntityPortalEvent event) {
        if (event.getEntity() instanceof Item item && crown.isCrown(item.getItemStack())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityUse(PlayerInteractEntityEvent event) {
        Entity target = event.getRightClicked();
        if ((target instanceof ItemFrame || target instanceof Allay)
                && crown.isCrown(event.getPlayer().getInventory().getItem(event.getHand()))) {
            deny(event, event.getPlayer());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (crown.isCrown(event.getPlayerItem())) deny(event, event.getPlayer());
    }

    /** Декоративные горшки и полки принимают предметы без открытия меню. */
    @EventHandler
    public void onBlockUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Material type = event.getClickedBlock().getType();
        boolean shelf = type.name().endsWith("_SHELF");
        if (!shelf && type != Material.DECORATED_POT) return;
        var inventory = event.getPlayer().getInventory();
        boolean risk = event.getItem() != null && crown.isCrown(event.getItem());
        if (shelf) { // запитанная полка меняет местами сразу весь хотбар
            for (int slot = 0; slot < 9; slot++) risk |= crown.isCrown(inventory.getItem(slot));
        }
        if (risk) deny(event, event.getPlayer());
    }

    /** Корона выпадает всегда: и при keepInventory, и при плагинах-«могилах». */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        ItemStack stack = crown.take(player);
        for (ItemStack dropped : event.getDrops()) {
            if (stack == null && crown.isCrown(dropped)) stack = dropped.clone();
        }
        event.getDrops().removeIf(crown::isCrown);
        event.getItemsToKeep().removeIf(crown::isCrown);
        combat.clear(player);
        if (stack != null) {
            crown.drop(player.getLocation(), stack); // устаревшая копия удалится сама при появлении
            plugin.broadcast("dropped");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (combat.inCombat(player)) {
            ItemStack stack = crown.take(player);
            if (stack != null) {
                crown.drop(player.getLocation(), stack);
                plugin.broadcast("dropped");
            }
        }
        combat.clear(player);
    }
}
