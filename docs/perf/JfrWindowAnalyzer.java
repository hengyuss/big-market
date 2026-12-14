import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import jdk.jfr.consumer.RecordedClass;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedMethod;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

/**
 * Summarizes only one workload window from a larger JFR recording.
 *
 * <p>Usage: java JfrWindowAnalyzer.java recording.jfr START_EPOCH_MS END_EPOCH_MS
 */
public final class JfrWindowAnalyzer {

    private static final long MIB = 1024L * 1024L;
    private static final DateTimeFormatter LOCAL_TIME =
        DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS")
            .withZone(ZoneId.systemDefault());

    private final Instant windowStart;
    private final Instant windowEnd;
    private final double windowSeconds;

    private long executionSamples;
    private long nativeSamples;
    private final Map<String, Long> executionByThread = new HashMap<>();
    private final Map<String, Long> executionLeafMethods = new HashMap<>();
    private final Map<String, Long> executionApplicationMethods = new HashMap<>();
    private final Map<String, Long> nativeByThread = new HashMap<>();
    private final Map<String, Long> nativeLeafMethods = new HashMap<>();

    private long gcCount;
    private long fullGcCount;
    private long gcPauseNanos;
    private long longestGcPauseNanos;
    private final List<TimedDuration> materialGcPauses = new ArrayList<>();
    private final List<Long> afterGcHeap = new ArrayList<>();

    private long cpuLoadSamples;
    private double jvmCpuSum;
    private double jvmCpuMax;

    private long socketReadCount;
    private long socketReadNanos;
    private long mysqlSocketReadCount;
    private long mysqlSocketReadNanos;
    private final Map<String, DurationCount> mysqlReadsByThread = new HashMap<>();

    private long threadParkCount;
    private long threadParkNanos;
    private final Map<String, DurationCount> parksByThread = new HashMap<>();
    private long monitorEnterCount;
    private long monitorEnterNanos;
    private long safepointCount;
    private long safepointNanos;
    private long deoptimizationCount;
    private long compilationCount;
    private long compilationNanos;

    private final Map<Long, AllocationSnapshot> threadAllocations = new HashMap<>();
    private final Map<String, Long> sampledAllocationBytesByClass = new HashMap<>();
    private final Map<String, Long> sampledAllocationBytesByApplicationMethod = new HashMap<>();
    private long sampledAllocationBytes;
    private long sampledAllocationCount;

    private JfrWindowAnalyzer(Instant windowStart, Instant windowEnd) {
        this.windowStart = windowStart;
        this.windowEnd = windowEnd;
        this.windowSeconds = Duration.between(windowStart, windowEnd).toNanos() / 1_000_000_000.0;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            System.err.println(
                "usage: java JfrWindowAnalyzer.java recording.jfr START_EPOCH_MS END_EPOCH_MS");
            System.exit(2);
        }

        Instant start = Instant.ofEpochMilli(Long.parseLong(args[1]));
        Instant end = Instant.ofEpochMilli(Long.parseLong(args[2]));
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("END_EPOCH_MS must be after START_EPOCH_MS");
        }

        JfrWindowAnalyzer analyzer = new JfrWindowAnalyzer(start, end);
        analyzer.read(Path.of(args[0]));
        analyzer.print();
    }

    private void read(Path recording) throws IOException {
        try (RecordingFile file = new RecordingFile(recording)) {
            while (file.hasMoreEvents()) {
                RecordedEvent event = file.readEvent();
                Instant eventTime = event.getStartTime();
                if (eventTime.isBefore(windowStart) || eventTime.isAfter(windowEnd)) {
                    continue;
                }
                accept(event);
            }
        }
    }

    private void accept(RecordedEvent event) {
        String eventName = event.getEventType().getName();
        switch (eventName) {
            case "jdk.ExecutionSample" -> acceptExecutionSample(event);
            case "jdk.NativeMethodSample" -> acceptNativeMethodSample(event);
            case "jdk.CPULoad" -> acceptCpuLoad(event);
            case "jdk.GarbageCollection" -> acceptGarbageCollection(event);
            case "jdk.GCHeapSummary" -> acceptHeapSummary(event);
            case "jdk.SocketRead" -> acceptSocketRead(event);
            case "jdk.ThreadPark" -> acceptThreadPark(event);
            case "jdk.JavaMonitorEnter" -> acceptMonitorEnter(event);
            case "jdk.SafepointBegin" -> {
                safepointCount++;
                safepointNanos += event.getDuration().toNanos();
            }
            case "jdk.Deoptimization" -> deoptimizationCount++;
            case "jdk.Compilation" -> {
                compilationCount++;
                compilationNanos += event.getDuration().toNanos();
            }
            case "jdk.ThreadAllocationStatistics" -> acceptThreadAllocation(event);
            case "jdk.ObjectAllocationSample" -> acceptObjectAllocationSample(event);
            default -> {
                // Only explicitly selected events are part of this report.
            }
        }
    }

    private void acceptExecutionSample(RecordedEvent event) {
        executionSamples++;
        RecordedThread thread = event.getThread("sampledThread");
        increment(executionByThread, threadCategory(threadName(thread)));

        RecordedStackTrace stackTrace = event.getStackTrace();
        if (stackTrace == null || stackTrace.getFrames().isEmpty()) {
            increment(executionLeafMethods, "<no Java stack>");
            return;
        }

        List<RecordedFrame> frames = stackTrace.getFrames();
        increment(executionLeafMethods, methodName(frames.get(0)));
        for (RecordedFrame frame : frames) {
            String method = methodName(frame);
            if (method.startsWith("com.hengyuss.")) {
                increment(executionApplicationMethods, method);
                break;
            }
        }
    }

    private void acceptNativeMethodSample(RecordedEvent event) {
        nativeSamples++;
        RecordedThread thread = event.getThread("sampledThread");
        increment(nativeByThread, threadCategory(threadName(thread)));
        RecordedStackTrace stackTrace = event.getStackTrace();
        if (stackTrace == null || stackTrace.getFrames().isEmpty()) {
            increment(nativeLeafMethods, "<no Java stack>");
            return;
        }
        increment(nativeLeafMethods, methodName(stackTrace.getFrames().get(0)));
    }

    private void acceptCpuLoad(RecordedEvent event) {
        double load = event.getFloat("jvmUser") + event.getFloat("jvmSystem");
        cpuLoadSamples++;
        jvmCpuSum += load;
        jvmCpuMax = Math.max(jvmCpuMax, load);
    }

    private void acceptGarbageCollection(RecordedEvent event) {
        gcCount++;
        String name = event.getString("name");
        if (name != null && name.toLowerCase(Locale.ROOT).contains("old")) {
            fullGcCount++;
        }

        long pause = event.getDuration("sumOfPauses").toNanos();
        gcPauseNanos += pause;
        longestGcPauseNanos = Math.max(longestGcPauseNanos, pause);
        if (pause >= Duration.ofMillis(20).toNanos()) {
            materialGcPauses.add(new TimedDuration(event.getStartTime(), pause));
        }
    }

    private void acceptHeapSummary(RecordedEvent event) {
        if ("After GC".equals(event.getString("when"))) {
            afterGcHeap.add(event.getLong("heapUsed"));
        }
    }

    private void acceptSocketRead(RecordedEvent event) {
        long duration = event.getDuration().toNanos();
        socketReadCount++;
        socketReadNanos += duration;

        // JDK 17 records the remote endpoint as host/address/port.
        int remotePort = event.getInt("port");
        if (remotePort == 3306) {
            mysqlSocketReadCount++;
            mysqlSocketReadNanos += duration;
            RecordedThread thread = event.getThread("eventThread");
            mysqlReadsByThread
                .computeIfAbsent(threadCategory(threadName(thread)), ignored -> new DurationCount())
                .add(duration);
        }
    }

    private void acceptThreadPark(RecordedEvent event) {
        long duration = event.getDuration().toNanos();
        threadParkCount++;
        threadParkNanos += duration;
        RecordedThread thread = event.getThread("eventThread");
        parksByThread
            .computeIfAbsent(threadCategory(threadName(thread)), ignored -> new DurationCount())
            .add(duration);
    }

    private void acceptMonitorEnter(RecordedEvent event) {
        monitorEnterCount++;
        monitorEnterNanos += event.getDuration().toNanos();
    }

    private void acceptThreadAllocation(RecordedEvent event) {
        RecordedThread thread = event.getThread("thread");
        if (thread == null) {
            return;
        }
        long threadId = thread.getJavaThreadId();
        long allocated = event.getLong("allocated");
        threadAllocations
            .computeIfAbsent(threadId, ignored -> new AllocationSnapshot(threadName(thread)))
            .record(event.getStartTime(), allocated);
    }

    private void acceptObjectAllocationSample(RecordedEvent event) {
        sampledAllocationCount++;
        long weight = event.getLong("weight");
        sampledAllocationBytes += weight;
        RecordedClass objectClass = event.getClass("objectClass");
        String className = objectClass == null ? "<unknown>" : objectClass.getName();
        sampledAllocationBytesByClass.merge(className, weight, Long::sum);

        RecordedStackTrace stackTrace = event.getStackTrace();
        if (stackTrace != null) {
            for (RecordedFrame frame : stackTrace.getFrames()) {
                String method = methodName(frame);
                if (method.startsWith("com.hengyuss.")) {
                    sampledAllocationBytesByApplicationMethod.merge(method, weight, Long::sum);
                    break;
                }
            }
        }
    }

    private void print() {
        System.out.printf("window_start=%s%n", LOCAL_TIME.format(windowStart));
        System.out.printf("window_end=%s%n", LOCAL_TIME.format(windowEnd));
        System.out.printf("window_seconds=%.3f%n%n", windowSeconds);

        System.out.println("[CPU]");
        System.out.printf("execution_samples=%d native_samples=%d%n", executionSamples, nativeSamples);
        System.out.printf(
            Locale.ROOT,
            "jfr_jvm_cpu_average=%.2f%% jfr_jvm_cpu_max=%.2f%% samples=%d%n",
            percent(cpuLoadSamples == 0 ? 0.0 : jvmCpuSum / cpuLoadSamples),
            percent(jvmCpuMax),
            cpuLoadSamples);
        printCountTop("execution_by_thread", executionByThread, 12, executionSamples);
        printCountTop("execution_leaf_methods", executionLeafMethods, 15, executionSamples);
        printCountTop("first_application_frame", executionApplicationMethods, 15, executionSamples);
        printCountTop("native_samples_by_thread", nativeByThread, 12, nativeSamples);
        printCountTop("native_leaf_methods", nativeLeafMethods, 12, nativeSamples);

        System.out.println("\n[GC_AND_HEAP]");
        System.out.printf(
            Locale.ROOT,
            "gc_count=%d old_gc_count=%d pause_total_ms=%.3f pause_overhead=%.4f%% longest_pause_ms=%.3f%n",
            gcCount,
            fullGcCount,
            millis(gcPauseNanos),
            windowSeconds == 0 ? 0 : millis(gcPauseNanos) / (windowSeconds * 10.0),
            millis(longestGcPauseNanos));
        if (!afterGcHeap.isEmpty()) {
            long min = afterGcHeap.stream().min(Long::compareTo).orElse(0L);
            long max = afterGcHeap.stream().max(Long::compareTo).orElse(0L);
            System.out.printf(
                Locale.ROOT,
                "after_gc_heap_mib first=%.2f last=%.2f min=%.2f max=%.2f samples=%d%n",
                mib(afterGcHeap.get(0)),
                mib(afterGcHeap.get(afterGcHeap.size() - 1)),
                mib(min),
                mib(max),
                afterGcHeap.size());
        }
        for (TimedDuration pause : materialGcPauses) {
            System.out.printf(
                Locale.ROOT,
                "gc_pause_over_20ms time=%s duration_ms=%.3f%n",
                LOCAL_TIME.format(pause.time),
                millis(pause.nanos));
        }

        System.out.println("\n[ALLOCATION]");
        long allocatedBytes = 0L;
        Map<String, Long> allocatedByThread = new HashMap<>();
        for (AllocationSnapshot snapshot : threadAllocations.values()) {
            long delta = snapshot.delta();
            if (delta > 0) {
                allocatedBytes += delta;
                allocatedByThread.merge(threadCategory(snapshot.threadName), delta, Long::sum);
            }
        }
        System.out.printf(
            Locale.ROOT,
            "thread_allocation_delta_mib=%.2f estimated_rate_mib_per_sec=%.2f%n",
            mib(allocatedBytes),
            windowSeconds == 0 ? 0 : mib(allocatedBytes) / windowSeconds);
        printByteTop("allocation_by_thread", allocatedByThread, 12, allocatedBytes);
        System.out.printf(
            Locale.ROOT,
            "allocation_samples=%d sampled_weight_mib=%.2f%n",
            sampledAllocationCount,
            mib(sampledAllocationBytes));
        printByteTop(
            "sampled_allocation_classes",
            sampledAllocationBytesByClass,
            15,
            sampledAllocationBytes);
        printByteTop(
            "sampled_allocation_first_application_frame",
            sampledAllocationBytesByApplicationMethod,
            15,
            sampledAllocationBytes);

        System.out.println("\n[WAIT_AND_RUNTIME]");
        System.out.printf(
            Locale.ROOT,
            "socket_read count=%d thread_wait_seconds=%.3f mysql_count=%d mysql_thread_wait_seconds=%.3f%n",
            socketReadCount,
            seconds(socketReadNanos),
            mysqlSocketReadCount,
            seconds(mysqlSocketReadNanos));
        printDurationTop("mysql_socket_read_by_thread", mysqlReadsByThread, 12);
        System.out.printf(
            Locale.ROOT,
            "thread_park count=%d thread_wait_seconds=%.3f monitor_enter_count=%d monitor_wait_ms=%.3f%n",
            threadParkCount,
            seconds(threadParkNanos),
            monitorEnterCount,
            millis(monitorEnterNanos));
        printDurationTop("thread_park_by_thread", parksByThread, 12);
        System.out.printf(
            Locale.ROOT,
            "safepoint_count=%d safepoint_begin_total_ms=%.3f deoptimizations=%d compilations=%d compilation_total_ms=%.3f%n",
            safepointCount,
            millis(safepointNanos),
            deoptimizationCount,
            compilationCount,
            millis(compilationNanos));
    }

    private static void printCountTop(
        String title, Map<String, Long> values, int limit, long total) {
        System.out.println(title + ":");
        sortedLongEntries(values).stream().limit(limit).forEach(entry ->
            System.out.printf(
                Locale.ROOT,
                "  %8d %6.2f%%  %s%n",
                entry.getValue(),
                total == 0 ? 0 : 100.0 * entry.getValue() / total,
                entry.getKey()));
    }

    private static void printByteTop(
        String title, Map<String, Long> values, int limit, long total) {
        System.out.println(title + ":");
        sortedLongEntries(values).stream().limit(limit).forEach(entry ->
            System.out.printf(
                Locale.ROOT,
                "  %10.2f MiB %6.2f%%  %s%n",
                mib(entry.getValue()),
                total == 0 ? 0 : 100.0 * entry.getValue() / total,
                entry.getKey()));
    }

    private static void printDurationTop(
        String title, Map<String, DurationCount> values, int limit) {
        System.out.println(title + ":");
        values.entrySet().stream()
            .sorted(Map.Entry.<String, DurationCount>comparingByValue(
                Comparator.comparingLong(value -> value.nanos)).reversed())
            .limit(limit)
            .forEach(entry -> System.out.printf(
                Locale.ROOT,
                "  %9.3f s %8d  %s%n",
                seconds(entry.getValue().nanos),
                entry.getValue().count,
                entry.getKey()));
    }

    private static List<Map.Entry<String, Long>> sortedLongEntries(
        Map<String, Long> values) {
        List<Map.Entry<String, Long>> entries = new ArrayList<>(values.entrySet());
        entries.sort(Map.Entry.<String, Long>comparingByValue().reversed());
        return entries;
    }

    private static String methodName(RecordedFrame frame) {
        RecordedMethod method = frame.getMethod();
        if (method == null || method.getType() == null) {
            return "<unknown>";
        }
        return method.getType().getName() + "." + method.getName();
    }

    private static String threadName(RecordedThread thread) {
        if (thread == null) {
            return "<unknown>";
        }
        String javaName = thread.getJavaName();
        return javaName == null ? thread.getOSName() : javaName;
    }

    private static String threadCategory(String threadName) {
        if (threadName == null) {
            return "<unknown>";
        }
        if (threadName.startsWith("http-nio-")) {
            return "HTTP request threads";
        }
        if (threadName.contains("RabbitListenerEndpointContainer")) {
            return "RabbitMQ consumers";
        }
        if (threadName.startsWith("redisson-")) {
            return "Redisson threads";
        }
        if (threadName.startsWith("scheduling-")) {
            return "Scheduled jobs";
        }
        if (threadName.startsWith("AMQP Connection")) {
            return "AMQP connection";
        }
        if (threadName.startsWith("HikariPool") || threadName.contains("connection adder")) {
            return "Hikari maintenance";
        }
        if (threadName.equals("main")) {
            return "main";
        }
        return "Other threads";
    }

    private static void increment(Map<String, Long> map, String key) {
        map.merge(key, 1L, Long::sum);
    }

    private static double percent(double fraction) {
        return fraction * 100.0;
    }

    private static double seconds(long nanos) {
        return nanos / 1_000_000_000.0;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static double mib(long bytes) {
        return bytes / (double) MIB;
    }

    private static final class DurationCount {
        private long count;
        private long nanos;

        private void add(long durationNanos) {
            count++;
            nanos += durationNanos;
        }
    }

    private static final class AllocationSnapshot {
        private final String threadName;
        private Instant firstTime;
        private Instant lastTime;
        private long first;
        private long last;

        private AllocationSnapshot(String threadName) {
            this.threadName = threadName;
        }

        private void record(Instant time, long allocated) {
            if (firstTime == null || time.isBefore(firstTime)) {
                firstTime = time;
                first = allocated;
            }
            if (lastTime == null || time.isAfter(lastTime)) {
                lastTime = time;
                last = allocated;
            }
        }

        private long delta() {
            return Math.max(0L, last - first);
        }
    }

    private record TimedDuration(Instant time, long nanos) {
    }
}
