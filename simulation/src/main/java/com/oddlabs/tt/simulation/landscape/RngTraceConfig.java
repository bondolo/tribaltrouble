package com.oddlabs.tt.simulation.landscape;

import com.oddlabs.tt.base.util.IntRangeFilter;
import java.util.Locale;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/// Parses `-DrngTraceTicks` tick filters and emits stack-annotated PRNG draw diagnostics.
final class RngTraceConfig {
  private static final int MAX_STACK_FRAMES = 6;
  private static final String RANDOM_CLASS = Random.class.getName();
  private static final String SIM_RANDOM_CLASS = LegacyTTSimulationRandom.class.getName();
  private static final String TRACE_CONFIG_CLASS = RngTraceConfig.class.getName();
  private static final StackWalker STACK_WALKER = StackWalker.getInstance();

  private final IntRangeFilter filter;
  private final IntSupplier tickSupplier;
  private final Consumer<String> sink;

  private RngTraceConfig(IntRangeFilter filter, IntSupplier tickSupplier, Consumer<String> sink) {
    this.filter = filter;
    this.tickSupplier = tickSupplier;
    this.sink = sink;
  }

  static @Nullable RngTraceConfig parse(@Nullable String spec, IntSupplier tickSupplier, Consumer<String> sink) {
    IntRangeFilter filter = IntRangeFilter.parseOrNull(spec);
    return filter != null ? new RngTraceConfig(filter, tickSupplier, sink) : null;
  }

  void traceIfMatching(long callCount, int bits, int value, long seed) {
    int tick = tickSupplier.getAsInt();
    if (!filter.matches(tick)) {
      return;
    }
    String callerStack =
        STACK_WALKER.walk(stream ->
            stream
                .filter(RngTraceConfig::isCallerFrame)
                .limit(MAX_STACK_FRAMES)
                .map(RngTraceConfig::formatFrame)
                .collect(Collectors.joining(" <- ")));
    sink.accept(
        String.format(
            Locale.ROOT,
            "RNG t=%d call=%d bits=%d val=%d seed=%012x %s",
            tick,
            callCount,
            bits,
            value,
            seed,
            callerStack));
  }

  private static boolean isCallerFrame(StackWalker.StackFrame frame) {
    String className = frame.getClassName();
    return !className.equals(TRACE_CONFIG_CLASS)
        && !className.equals(SIM_RANDOM_CLASS)
        && !className.equals(RANDOM_CLASS);
  }

  private static String formatFrame(StackWalker.StackFrame frame) {
    String className = frame.getClassName();
    int lastDot = className.lastIndexOf('.');
    String simpleName = lastDot >= 0 ? className.substring(lastDot + 1) : className;
    String fileName = frame.getFileName();
    int lineNumber = frame.getLineNumber();
    String location = fileName != null ? fileName + ":" + lineNumber : "unknown";
    return simpleName + "." + frame.getMethodName() + "(" + location + ")";
  }
}
