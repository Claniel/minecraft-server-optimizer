package io.github.claniel.optimizer.gui;

import io.github.claniel.optimizer.analyze.Finding;
import io.github.claniel.optimizer.report.Chat;
import io.github.claniel.optimizer.report.ScanResult;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * A simple chest view of the last scan (Paper only). Click a finding to see
 * it in chat; shift click an applicable one to preview the change. It never
 * writes anything by itself: the chat confirm step still applies.
 */
public final class FindingsGui implements Listener {
    private static final int PER_PAGE = 45;
    private final BiConsumer<Player, String> runCommand;

    /** @param runCommand closes the view and runs the command for the player, on the next tick */
    public FindingsGui(BiConsumer<Player, String> runCommand) {
        this.runCommand = runCommand;
    }

    /** Marks our inventories and remembers what each slot shows. */
    static final class Holder implements InventoryHolder {
        final List<Finding> shown = new ArrayList<>();
        final int page;
        final int pages;
        Inventory inventory;

        Holder(int page, int pages) {
            this.page = page;
            this.pages = pages;
        }

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }
    }

    public void open(Player p, ScanResult r, int page) {
        List<Finding> all = r.analysis().findings();
        int pages = Math.max(1, (all.size() + PER_PAGE - 1) / PER_PAGE);
        int pg = Math.min(Math.max(1, page), pages);
        Holder h = new Holder(pg, pages);
        Inventory inv = Bukkit.createInventory(h, 54, Component.text("Server scan: " + r.counts()));
        h.inventory = inv;
        int slot = 0;
        for (int i = (pg - 1) * PER_PAGE; i < Math.min(all.size(), pg * PER_PAGE); i++) {
            Finding f = all.get(i);
            inv.setItem(slot++, item(f));
            h.shown.add(f);
        }
        if (pg > 1) {
            inv.setItem(45, button(Material.ARROW, "Previous page"));
        }
        inv.setItem(49, button(Material.BOOK, "Page " + pg + " of " + pages + ". Click a finding for details, "
                + "shift click to preview a change."));
        if (pg < pages) {
            inv.setItem(53, button(Material.ARROW, "Next page"));
        }
        p.openInventory(inv);
    }

    private static ItemStack item(Finding f) {
        Material m = switch (f.severity()) {
            case CRITICAL -> Material.RED_CONCRETE;
            case RECOMMENDED -> Material.ORANGE_CONCRETE;
            case OPTIONAL -> Material.LIGHT_BLUE_CONCRETE;
        };
        NamedTextColor color = switch (f.severity()) {
            case CRITICAL -> NamedTextColor.RED;
            case RECOMMENDED -> NamedTextColor.GOLD;
            case OPTIONAL -> NamedTextColor.AQUA;
        };
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text(f.title(), color).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        lore.add(gray(f.severity().label() + " | " + f.category() + " | gameplay " + f.gameplay()));
        for (String l : Chat.wrap(f.what(), 40)) {
            lore.add(gray(l));
        }
        lore.add(Component.empty());
        for (String l : Chat.wrap("Change: " + f.change(), 40)) {
            lore.add(Component.text(l, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false));
        }
        lore.add(Component.empty());
        lore.add(gray(f.applicable() ? "Shift click: preview this change" : "Click: details in chat"));
        meta.lore(lore);
        it.setItemMeta(meta);
        return it;
    }

    private static Component gray(String s) {
        return Component.text(s, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack button(Material m, String text) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text(text, NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
        it.setItemMeta(meta);
        return it;
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) {
            return;
        }
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getView().getTopInventory()) {
            return;
        }
        int slot = e.getRawSlot();
        if (slot == 45 && h.page > 1) {
            runCommand.accept(p, "advisor gui " + (h.page - 1));
        } else if (slot == 53 && h.page < h.pages) {
            runCommand.accept(p, "advisor gui " + (h.page + 1));
        } else if (slot >= 0 && slot < h.shown.size()) {
            Finding f = h.shown.get(slot);
            boolean shift = e.getClick() == ClickType.SHIFT_LEFT || e.getClick() == ClickType.SHIFT_RIGHT;
            runCommand.accept(p, (shift && f.applicable() ? "advisor apply " : "advisor show ") + f.id());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) {
            e.setCancelled(true);
        }
    }
}
