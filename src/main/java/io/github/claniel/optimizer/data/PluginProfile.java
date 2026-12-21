package io.github.claniel.optimizer.data;

import java.util.List;

/** One plugin from plugin-profiles.json. */
public record PluginProfile(
        String id,
        String name,
        List<String> jarNames,
        String category,
        String homepage,
        String docs,
        String status,
        String lastRelease,
        String latestMc,
        Object foliaSupport,
        String replacedBy,
        List<Note> lagSources,
        List<PluginSetting> settings,
        List<Note> tips) {

    /** A lag source or a tip, with the link it comes from. */
    public record Note(String text, String source) {
    }

    /** A setting in the plugin's own config. {@code suggest} is null when there is no single good value. */
    public record PluginSetting(String file, String path, Object defaultValue, Object suggest, String why,
                                String gameplayImpact, String source) {
    }

    public boolean matches(String pluginName) {
        for (String n : jarNames) {
            if (n.equalsIgnoreCase(pluginName)) {
                return true;
            }
        }
        return false;
    }
}
