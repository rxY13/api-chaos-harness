package lab;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Timing {
    record Sample(long start, long end) {}
    record Stats(long spreadUs, long p50ns, long p95ns, long p99ns, double ops) {}

    static long percentile(long[] sorted, int p) {
        if (p<1 || p>100 || sorted.length==0) throw new IllegalArgumentException();
        return sorted[(int)((p * (long)sorted.length + 99) / 100 - 1)];
    }

    static ExecutorService workers(int n) {
        return Executors.newFixedThreadPool(n,Thread.ofPlatform().daemon().name("fixture-",0).factory());
    }

    static void stop(ExecutorService pool,CyclicBarrier gate,List<? extends Future<?>> tasks)
            throws TimeoutException {
        tasks.forEach(t->t.cancel(true));
        gate.reset();
        pool.shutdownNow();
        try {
            if (!pool.awaitTermination(2,TimeUnit.SECONDS)) throw new TimeoutException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static Stats measure(int workers, int rounds) throws Exception {
        if (workers < 1 || workers > 16 || rounds < 1 || rounds > 500)
            throw new IllegalArgumentException();
        var gate = new CyclicBarrier(workers);
        var count = new AtomicInteger();
        long[] durations = new long[workers * rounds];
        long[] spreads = new long[rounds];
        long elapsed;
        var pool = workers(workers);
        List<Future<Sample>> tasks = new ArrayList<>();
        try {
            long start = System.nanoTime();
            for (int r = 0; r < rounds; r++) {
                tasks.clear();
                for (int i = 0; i < workers; i++) {
                    tasks.add(pool.submit(() -> {
                        gate.await(3, TimeUnit.SECONDS);
                        long t = System.nanoTime();
                        count.incrementAndGet();
                        return new Sample(t, System.nanoTime());
                    }));
                }
                long first = Long.MAX_VALUE, last = Long.MIN_VALUE;
                for (int i = 0; i < workers; i++) {
                    Sample s = tasks.get(i).get(5, TimeUnit.SECONDS);
                    durations[r * workers + i] = s.end - s.start;
                    first = Math.min(first, s.start);
                    last = Math.max(last, s.start);
                }
                spreads[r] = (last - first) / 1000;
            }
            elapsed = System.nanoTime() - start;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            stop(pool,gate,tasks);
        }
        if (count.get() != durations.length) throw new IllegalStateException();
        Arrays.sort(durations);
        Arrays.sort(spreads);
        return new Stats(percentile(spreads,95), percentile(durations,50),
            percentile(durations,95), percentile(durations,99), count.get() * 1e9 / Math.max(1,elapsed));
    }

    public static void main(String[] args) throws Exception {
        for (int n : new int[]{2,4,8,16}) {
            measure(n, 30);
            Stats s = measure(n, 300);
            System.out.printf(Locale.ROOT,"| %d | %d | %d | %d | %d | %.0f |%n",
                n, s.spreadUs, s.p50ns, s.p95ns, s.p99ns, s.ops);
        }
    }
}
