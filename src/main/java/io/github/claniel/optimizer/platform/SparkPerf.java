package io.github.claniel.optimizer.platform;

import io.github.claniel.optimizer.scan.ServerSnapshot;
import me.lucko.spark.api.Spark;
import me.lucko.spark.api.SparkProvider;
import me.lucko.spark.api.statistic.misc.DoubleAverageInfo;
import me.lucko.spark.api.statistic.types.DoubleStatistic;
import me.lucko.spark.api.statistic.types.GenericStatistic;
import me.lucko.spark.api.statistic.StatisticWindow;

/** Reads TPS and MSPT from spark. Only loaded when the spark plugin is enabled. */
final class SparkPerf {
    private SparkPerf() {
    }

    static ServerSnapshot.Perf read() {
        Spark spark = SparkProvider.get();
        Double t1 = null;
        Double t5 = null;
        Double t15 = null;
        DoubleStatistic<StatisticWindow.TicksPerSecond> tps = spark.tps();
        if (tps != null) {
            t1 = tps.poll(StatisticWindow.TicksPerSecond.MINUTES_1);
            t5 = tps.poll(StatisticWindow.TicksPerSecond.MINUTES_5);
            t15 = tps.poll(StatisticWindow.TicksPerSecond.MINUTES_15);
        }
        Double mean = null;
        Double p95 = null;
        GenericStatistic<DoubleAverageInfo, StatisticWindow.MillisPerTick> mspt = spark.mspt();
        if (mspt != null) {
            DoubleAverageInfo info = mspt.poll(StatisticWindow.MillisPerTick.MINUTES_1);
            mean = info.mean();
            p95 = info.percentile95th();
        }
        return new ServerSnapshot.Perf("spark", t1, t5, t15, mean, p95,
                mspt == null ? "spark does not track MSPT on this server" : null);
    }
}
