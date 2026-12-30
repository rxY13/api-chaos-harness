package lab;

import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

final class ConcurrentSuite {
    static void verify(ObjectNode row,String state,int pending,int approved) {
        var data = row.path("response");
        Sanitizer.compare(row,"state",TextNode.valueOf(state),TextNode.valueOf(data.path("state").asText()));
        Sanitizer.compare(row,"pending",IntNode.valueOf(pending),data.path("pending"));
        Sanitizer.compare(row,"stock",IntNode.valueOf(10-3*approved),data.path("stock"));
        Sanitizer.compare(row,"approved",IntNode.valueOf(approved),data.path("approved"));
        Sanitizer.compare(row,"sold",IntNode.valueOf(3*approved),data.path("sold"));
        boolean ok = !row.has("mismatches");
        row.put("ok",ok);
        if (!ok) throw new IllegalStateException("ledger");
    }

    static void concurrent(LocalApi api,ObjectNode report) throws Exception {
        var metrics = report.putObject("concurrency");
        var same = metrics.putObject("sameOrder");
        api.check("login",null,report.objectNode(),200,same.putObject("login"));
        api.isolation(metrics.putObject("isolation"));
        var order = same.putObject("create");
        api.check("create",null,report.objectNode().put("units",3),201,order);
        String idOne = order.at("/response/id").asText();
        var repeats = same.putArray("calls");
        var barrier = new CyclicBarrier(4);
        var executor = Timing.workers(4);
        List<Future<ObjectNode>> jobs = new ArrayList<>();
        try {
            for (int i=0;i<4;i++) jobs.add(executor.submit(()->{
                var row = report.objectNode();
                barrier.await(3,TimeUnit.SECONDS);
                api.call("approve",idOne,row.objectNode(),row);
                return row;
            }));
            int successes = 0;
            for (var job : jobs) {
                var row = job.get(7,TimeUnit.SECONDS);
                repeats.add(row);
                if (row.path("status").asInt()==200) successes++;
                else if (row.path("status").asInt()!=409) throw new IllegalStateException("replay");
                if (!idOne.equals(row.at("/response/id").asText()) || !"v1".equals(row.path("header").asText()))
                    throw new IllegalStateException("replay");
                verify(row,"APPROVED",0,1);
            }
            if (successes!=1) throw new IllegalStateException("replay");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            Timing.stop(executor,barrier,jobs);
        }
        var setup = metrics.putArray("setup");
        api.check("login",null,report.objectNode(),200,setup.addObject());
        List<String> ids = new ArrayList<>();
        for (int i=0;i<4;i++) {
            var row = setup.addObject();
            api.check("create",null,report.objectNode().put("units",3),201,row);
            verify(row,"PENDING",i+1,0);
            ids.add(row.at("/response/id").asText());
        }
        if (new HashSet<>(ids).size()!=4) throw new IllegalStateException("ids");
        var rows = metrics.putArray("calls");
        long[] times = new long[8];
        var start = new AtomicLong();
        var gate = new CyclicBarrier(8,()->start.set(System.nanoTime()));
        var pool = Timing.workers(8);
        List<Future<ObjectNode>> tasks = new ArrayList<>();
        try {
            long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            for (int i=0;i<8;i++) {
                String id = ids.get(i%4);
                tasks.add(pool.submit(()->{
                    var row = report.objectNode().put("order",id);
                    gate.await(3,TimeUnit.SECONDS);
                    api.call("approve",id,row.objectNode(),row);
                    return row;
                }));
            }
            for (var task : tasks) rows.add(task.get(deadline-System.nanoTime(),TimeUnit.NANOSECONDS));
            metrics.put("elapsedNs",System.nanoTime()-start.get());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } finally {
            Timing.stop(pool,gate,tasks);
        }
        Set<String> winners = new HashSet<>();
        for (int i=0;i<8;i++) {
            var row = (ObjectNode)rows.get(i);
            times[i] = row.path("ns").asLong();
            int code = row.path("status").asInt();
            String id = row.path("order").asText();
            int n = row.at("/response/approved").asInt(-1);
            if (!id.equals(row.at("/response/id").asText()) || !"v1".equals(row.path("header").asText())
                || n<1 || n>3 || !(code==409 || code==200 && winners.add(id)))
                throw new IllegalStateException("approval");
            verify(row,code==409 && n==3 && "PENDING".equals(row.at("/response/state").asText()) ? "PENDING":"APPROVED",4-n,n);
        }
        for (var row : rows) {
            String state = winners.contains(row.path("order").asText())?"APPROVED":"PENDING";
            if (!state.equals(row.at("/response/state").asText())) throw new IllegalStateException("replay");
        }
        var summary = metrics.putObject("summary");
        api.check("summary",null,report.objectNode(),200,summary);
        verify(summary,"",1,3);
        if (winners.size()!=3) throw new IllegalStateException("conservation");
        Arrays.sort(times);
        metrics.put("ops",8e9/Math.max(1,metrics.path("elapsedNs").asLong()))
            .put("p50ms",Timing.percentile(times,50)/1e6)
            .put("p95ms",Timing.percentile(times,95)/1e6)
            .put("p99ms",Timing.percentile(times,99)/1e6).put("ok",true);
    }
}
