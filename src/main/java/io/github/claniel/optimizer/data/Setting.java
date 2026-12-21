package io.github.claniel.optimizer.data;

import java.util.List;
import java.util.Map;

/** One server setting from recommendations.json. */
public record Setting(
        String id,
        String file,
        String path,
        List<String> software,
        String type,
        Object defaultValue,
        Object recommendedValue,
        Double min,
        Double max,
        String recommendedText,
        Map<String, Object> byPlaystyle,
        List<PlayerStep> byPlayers,
        String gameplayImpact,
        String summary,
        String page,
        List<Measurement> measured,
        boolean benchmarked,
        List<String> sources) {

    /** A by_players step: up to {@code max} players use {@code value}. */
    public record PlayerStep(long max, Object value) {
    }

    /** One benchmark result that recommendations.json carries for a setting. */
    public record Measurement(String minecraft, String software, String group, String variant, String label,
                              String metric, Double baselineMean, Double mean, Double changePct, Double p,
                              Integer runs, String verdict, String date) {
    }

    public boolean hasRange() {
        return min != null && max != null;
    }

    /** True when the advice is "keep the default". */
    public boolean keepDefault() {
        return recommendedValue != null && Values.same(recommendedValue, defaultValue)
                && byPlaystyle == null && byPlayers == null;
    }

    /** The value for a server profile: players first, then playstyle, then the general suggestion. */
    public Object pick(String playstyle, Integer players) {
        if (byPlayers != null && players != null) {
            for (PlayerStep step : byPlayers) {
                if (players <= step.max()) {
                    return step.value();
                }
            }
        }
        if (byPlaystyle != null && playstyle != null && byPlaystyle.containsKey(playstyle)) {
            return byPlaystyle.get(playstyle);
        }
        return recommendedValue;
    }

    /** True when the value for this profile comes from by_players or by_playstyle. */
    public boolean profileSpecific(String playstyle, Integer players) {
        return (byPlayers != null && players != null) || (byPlaystyle != null && byPlaystyle.containsKey(playstyle));
    }

    public String pageUrl(String homepage) {
        if (page == null || page.isEmpty()) {
            return homepage;
        }
        return homepage + page + "/";
    }
}
