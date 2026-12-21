package io.github.claniel.optimizer.platform;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Runs code on the right thread. Paper and Spigot use the Bukkit scheduler;
 * Folia has no main thread, so it uses the global region, the player's own
 * scheduler and the async scheduler instead.
 */
public interface Tasks {
    /** Off the server threads: file reads and writes, downloads. */
    void async(Runnable r);

    /** The main thread, or Folia's global region. */
    void global(Runnable r);

    /** A thread where it is safe to talk to this sender and open its inventory. */
    void forSender(CommandSender sender, Runnable r);

    /** Like {@link #forSender} but always on a later tick, never inside the current event. */
    void nextTick(CommandSender sender, Runnable r);

    static Tasks create(Plugin plugin, boolean folia) {
        return folia ? new FoliaTasks(plugin) : new BukkitTasks(plugin);
    }

    /** Paper, Purpur, Spigot. */
    final class BukkitTasks implements Tasks {
        private final Plugin plugin;

        BukkitTasks(Plugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public void async(Runnable r) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, r);
        }

        @Override
        public void global(Runnable r) {
            if (Bukkit.isPrimaryThread()) {
                r.run();
            } else {
                Bukkit.getScheduler().runTask(plugin, r);
            }
        }

        @Override
        public void forSender(CommandSender sender, Runnable r) {
            global(r);
        }

        @Override
        public void nextTick(CommandSender sender, Runnable r) {
            Bukkit.getScheduler().runTask(plugin, r);
        }
    }

    /** Folia: the scheduler API Paper added for regionised servers. */
    final class FoliaTasks implements Tasks {
        private final Plugin plugin;

        FoliaTasks(Plugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public void async(Runnable r) {
            Bukkit.getAsyncScheduler().runNow(plugin, t -> r.run());
        }

        @Override
        public void global(Runnable r) {
            Bukkit.getGlobalRegionScheduler().execute(plugin, r);
        }

        @Override
        public void forSender(CommandSender sender, Runnable r) {
            if (sender instanceof Player p) {
                p.getScheduler().run(plugin, t -> r.run(), null);
            } else {
                global(r);
            }
        }

        @Override
        public void nextTick(CommandSender sender, Runnable r) {
            if (sender instanceof Player p) {
                p.getScheduler().runDelayed(plugin, t -> r.run(), null, 1L);
            } else {
                Bukkit.getGlobalRegionScheduler().runDelayed(plugin, t -> r.run(), 1L);
            }
        }
    }
}
