package io.github.claniel.optimizer.report;

import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Chat lines made of segments that can be clicked and hovered. On Paper they
 * become Adventure components; on Spigot plain colored text, without clicks.
 */
public final class Chat {
    private Chat() {
    }

    /** A piece of a line. {@code run} is a command run on click, {@code suggest} one put in the chat box. */
    public record Seg(String text, String color, boolean bold, String run, String suggest, String hover) {
        public static Seg t(String text) {
            return new Seg(text, "gray", false, null, null, null);
        }

        public static Seg c(String text, String color) {
            return new Seg(text, color, false, null, null, null);
        }

        public static Seg b(String text, String color) {
            return new Seg(text, color, true, null, null, null);
        }

        public Seg run(String command, String hoverText) {
            return new Seg(text, color, bold, command, null, hoverText);
        }

        public Seg suggest(String command, String hoverText) {
            return new Seg(text, color, bold, null, command, hoverText);
        }

        public Seg hover(String hoverText) {
            return new Seg(text, color, bold, run, suggest, hoverText);
        }
    }

    /** Sends lines to someone. */
    public interface Out {
        void send(CommandSender to, List<Seg> line);

        default void send(CommandSender to, Seg... segs) {
            send(to, List.of(segs));
        }

        default void plain(CommandSender to, String text) {
            send(to, List.of(Seg.t(text)));
        }
    }

    public static Out create(boolean adventure) {
        if (adventure) {
            try {
                return new AdventureOut();
            } catch (LinkageError e) {
                return new LegacyOut();
            }
        }
        return new LegacyOut();
    }

    private static final Map<String, String> CODES = Map.of("red", "\u00a7c", "gold", "\u00a76", "yellow", "\u00a7e",
            "green", "\u00a7a", "aqua", "\u00a7b", "gray", "\u00a77", "dark_gray", "\u00a78", "white", "\u00a7f");

    /** Spigot: section sign colors, no clicks. */
    static final class LegacyOut implements Out {
        @Override
        public void send(CommandSender to, List<Seg> line) {
            StringBuilder sb = new StringBuilder();
            for (Seg s : line) {
                sb.append(CODES.getOrDefault(s.color(), "\u00a77"));
                if (s.bold()) {
                    sb.append("\u00a7l");
                }
                sb.append(s.text());
                sb.append("\u00a7r");
            }
            to.sendMessage(sb.toString());
        }
    }

    /** Wraps long text at spaces, for lore lines and narrow chat. */
    public static List<String> wrap(String text, int width) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() > 0 && line.length() + word.length() + 1 > width) {
                out.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(word);
        }
        if (line.length() > 0) {
            out.add(line.toString());
        }
        return out;
    }
}
