package io.github.claniel.optimizer.report;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.CommandSender;

import java.util.List;

/** Paper: clickable and hoverable chat. Only loaded on servers that ship Adventure. */
final class AdventureOut implements Chat.Out {
    AdventureOut() {
        // Fails here, not later, when Adventure is missing.
        Component.empty();
    }

    @Override
    public void send(CommandSender to, List<Chat.Seg> line) {
        TextComponent.Builder b = Component.text();
        for (Chat.Seg s : line) {
            NamedTextColor color = NamedTextColor.NAMES.value(s.color());
            Component c = Component.text(s.text(), color == null ? NamedTextColor.GRAY : color);
            if (s.bold()) {
                c = c.decorate(TextDecoration.BOLD);
            }
            if (s.run() != null) {
                c = c.clickEvent(ClickEvent.runCommand(s.run()));
            } else if (s.suggest() != null) {
                c = c.clickEvent(ClickEvent.suggestCommand(s.suggest()));
            }
            if (s.hover() != null) {
                c = c.hoverEvent(HoverEvent.showText(Component.text(s.hover())));
            }
            b.append(c);
        }
        to.sendMessage(b.build());
    }
}
