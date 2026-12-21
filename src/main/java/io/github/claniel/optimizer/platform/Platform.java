package io.github.claniel.optimizer.platform;

import io.github.claniel.optimizer.scan.ServerSnapshot;
import org.bukkit.Bukkit;

import java.util.Locale;

/**
 * Which server software runs the plugin and what it can do there.
 *
 * <ul>
 *   <li>Paper, Purpur, Leaf and other Paper forks: everything.</li>
 *   <li>Folia: scan, report and apply; world and entity counts are skipped
 *       because each region ticks on its own thread.</li>
 *   <li>Spigot and CraftBukkit: scan and report only. They lack the Paper
 *       config files and APIs, and the main advice there is to move to Paper.</li>
 * </ul>
 */
public record Platform(ServerSnapshot.Software software, boolean paperApi, boolean folia) {

    public static Platform detect() {
        boolean folia = has("io.papermc.paper.threadedregions.RegionizedServer");
        boolean purpur = has("org.purpurmc.purpur.PurpurConfig");
        boolean paper = has("io.papermc.paper.configuration.Configuration") || has("com.destroystokyo.paper.PaperConfig");
        boolean spigot = has("org.spigotmc.SpigotConfig");
        String name = Bukkit.getName();
        boolean leaf = name.equalsIgnoreCase("Leaf") || has("org.dreeam.leaf.config.LeafConfig");
        String key;
        if (folia) {
            key = "folia";
        } else if (leaf) {
            key = "leaf";
        } else if (purpur) {
            key = "purpur";
        } else if (paper) {
            key = "paper";
        } else if (spigot) {
            key = "spigot";
            // Spigot reports itself as CraftBukkit; Bukkit.getVersion() says Spigot.
            if (name.equalsIgnoreCase("CraftBukkit")) {
                name = "Spigot";
            }
        } else {
            key = "craftbukkit";
        }
        String mc = minecraftVersion();
        return new Platform(new ServerSnapshot.Software(key, name, Bukkit.getVersion(), mc, folia), paper || folia, folia);
    }

    private static String minecraftVersion() {
        try {
            return Bukkit.getMinecraftVersion();
        } catch (NoSuchMethodError | UnsupportedOperationException e) {
            String b = Bukkit.getBukkitVersion();
            int dash = b.indexOf('-');
            return dash > 0 ? b.substring(0, dash) : b;
        }
    }

    static boolean has(String cls) {
        try {
            Class.forName(cls, false, Platform.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /** Why /advisor apply does not run here, or null when it does. */
    public String applyBlocked() {
        if (!paperApi) {
            return "Apply works on Paper, Purpur and Folia. On " + software.name()
                    + " copy the changes from the report by hand.";
        }
        return null;
    }

    public boolean worldsSupported() {
        return !folia;
    }

    public String describe() {
        return software.name() + " " + software.minecraft() + (folia ? " (Folia)" : "")
                + (paperApi ? "" : " (scan only)");
    }

    public String key() {
        return software.key().toLowerCase(Locale.ROOT);
    }
}
