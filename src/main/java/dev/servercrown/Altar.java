package dev.servercrown;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Временный алтарь. Прежние блоки записываются в data.yml,
 * поэтому местность восстановится даже после падения сервера.
 */
final class Altar {
    private final CrownPlugin plugin;
    private final Map<Block, String> original = new LinkedHashMap<>();
    private ItemDisplay display;

    Altar(CrownPlugin plugin) {
        this.plugin = plugin;
    }

    void build(Location center) {
        Material base = material("event.altar.base", Material.POLISHED_BLACKSTONE_BRICKS);
        Material pillar = material("event.altar.pillar", Material.GOLD_BLOCK);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) set(center.clone().add(x, -1, z).getBlock(), base);
        }
        set(center.getBlock(), pillar);
        save();
        // Корона на алтаре это лишь картинка, подобрать её нельзя.
        display = center.getWorld().spawn(center.clone().add(0.5, 1.6, 0.5), ItemDisplay.class, d -> {
            d.setItemStack(new ItemStack(Material.GOLDEN_HELMET));
            d.setPersistent(false);
            d.setGlowing(true);
            d.setBillboard(ItemDisplay.Billboard.VERTICAL);
        });
    }

    private Material material(String path, Material fallback) {
        Material material = Material.matchMaterial(plugin.getConfig().getString(path, ""));
        return material != null && material.isBlock() ? material : fallback;
    }

    private void set(Block block, Material type) {
        if (block.getState() instanceof TileState) return; // сундуки и прочее не перезаписываем
        original.putIfAbsent(block, block.getBlockData().getAsString());
        block.setType(type, false);
    }

    boolean contains(Block block) { return original.containsKey(block); }

    void removeDisplay() {
        if (display != null) display.remove();
        display = null;
    }

    private void save() {
        List<String> lines = new ArrayList<>(plugin.data().getStringList("altar"));
        original.forEach((b, data) -> lines.add(b.getWorld().getName() + ";" + b.getX() + ";"
                + b.getY() + ";" + b.getZ() + ";" + data));
        plugin.data().set("altar", lines);
        plugin.saveData();
    }

    /** Восстанавливает все записанные блоки. */
    static void restore(CrownPlugin plugin) {
        for (String line : plugin.data().getStringList("altar")) {
            String[] p = line.split(";", 5);
            World world = Bukkit.getWorld(p[0]);
            if (world == null) continue;
            world.getBlockAt(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]))
                    .setBlockData(Bukkit.createBlockData(p[4]), false);
        }
        plugin.data().set("altar", null);
        plugin.saveData();
    }
}
