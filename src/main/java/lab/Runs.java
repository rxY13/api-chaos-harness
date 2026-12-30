package lab;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.time.Instant;
import java.util.concurrent.Semaphore;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@RestController
class Runs {
    private final ObjectMapper json;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ServletWebServerApplicationContext context;
    private final Semaphore slot = new Semaphore(1,true);

    Runs(ObjectMapper json, JdbcTemplate db, TransactionTemplate tx, ServletWebServerApplicationContext context) {
        this.json = json;
        this.db = db;
        this.tx = tx;
        this.context = context;
    }

    @GetMapping(value="/runs", produces="application/json")
    ArrayNode history() {
        var rows = json.createArrayNode();
        db.query("select id,result from runs where char_length(result)<=65536 order by id desc limit 30",
            (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                var item = parse(rs.getLong(1),rs.getString(2));
                if (item!=null) rows.add(item);
            });
        return rows;
    }

    private ObjectNode parse(long id,String raw) {
        try {
            if (json.readTree(raw) instanceof ObjectNode item && item.path("time").isTextual()
                    && item.path("steps").isArray()) {
                for (var step : item.path("steps")) if (!step.isObject()) return null;
                Sanitizer.redact(item);
                return item.put("id",id);
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException ignored) {
            // Ignore unreadable legacy records.
        }
        return null;
    }

    ObjectNode find(String key) {
        if (key.matches("[0-9]{1,18}")) {
            long id = Long.parseLong(key);
            var data = db.queryForList("select result from runs where id=? and char_length(result)<=65536",
                String.class,id);
            if (!data.isEmpty()) return parse(id,data.getFirst());
        } else {
            for (var item : history()) if (key.equals(item.path("time").asText())) return (ObjectNode)item;
        }
        return null;
    }

    @PostMapping(value="/runs", consumes="application/json")
    ObjectNode run(@RequestBody JsonNode options) throws Exception {
        if (!options.isObject() || options.size()!=(options.has("units")?1:0)
                || options.has("units") && !options.get("units").isInt())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        int units = options.path("units").asInt(3);
        if (units<1 || units>10) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (!slot.tryAcquire()) throw new ResponseStatusException(HttpStatus.CONFLICT);
        try (var stream = new ClassPathResource("suite.json").getInputStream();
             var api = new LocalApi(json,context.getWebServer().getPort())) {
            var report = json.createObjectNode().put("time",Instant.now().toString())
                .put("units",units).put("ok",false);
            var steps = report.putArray("steps");
            var suite = json.readTree(stream);
            report.put("expected",suite.size());
            String phase = "状态机";
            try {
                String id = null;
                for (JsonNode step : suite) {
                    String action = step.path("action").asText();
                    ObjectNode row = steps.addObject().put("name",step.path("name").asText())
                        .put("sla",step.path("sla").asInt()).put("ok",false);
                    if ("id".equals(step.path("extract").asText())) ((ObjectNode)step).put("units",units);
                    if ("approve".equals(action)) ((ObjectNode)step.get("expect")).put("$.stock",10-units);
                    row.set("contract",step);
                    var body = json.createObjectNode();
                    if (step.has("units")) body.set("units",step.get("units"));
                    var data = api.call(action,id,body,row);
                    Sanitizer.compare(row,"status",step.get("status"),row.get("status"));
                    Sanitizer.compare(row,"header",TextNode.valueOf("v1"),row.get("header"));
                    if ("id".equals(step.path("extract").asText())) id = data.path("id").asText();
                    if (row.path("ns").asLong()>row.path("sla").asLong()*1_000_000)
                        Sanitizer.compare(row,"slaMs",row.get("sla"),row.get("ms"));
                    compareFields(data,step.get("expect"),row);
                    if (id!=null) Sanitizer.compare(row,"id",TextNode.valueOf(id),data.path("id"));
                    if (row.has("mismatches")) throw new IllegalStateException("fields");
                    row.put("ok",true);
                }
                phase = "边界值";
                Checks.boundaries(api,report,json);
                phase = "并发审批";
                ConcurrentSuite.concurrent(api,report);
                report.put("ok",true);
            } catch (Exception e) {
                report.putObject("failure").put("phase",phase).put("error",
                    e.getClass()==IllegalStateException.class && java.util.Set.of("contract","fields","SLA",
                        "ledger","ids","approval","replay","conservation").contains(String.valueOf(e.getMessage()))
                    ? e.getMessage() : e.getClass().getSimpleName());
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            }
            String raw = json.writeValueAsString(Sanitizer.redact(report));
            if (raw.length()>65536) throw new IllegalStateException("report size");
            Long key = tx.execute(status->{
                var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
                int changed = db.update(conn->{
                    var stmt = conn.prepareStatement("insert into runs(result) values (?)",new String[]{"id"});
                    stmt.setString(1,raw);
                    return stmt;
                },keys);
                if (changed!=1 || keys.getKey()==null) throw new IllegalStateException("insert");
                return keys.getKey().longValue();
            });
            report.put("id",key);
            return report;
        } finally {
            slot.release();
        }
    }

    static boolean matches(JsonNode data, JsonNode expected) {
        var row = JsonNodeFactory.instance.objectNode();
        compareFields(data,expected,row);
        return !row.has("mismatches");
    }

    static void compareFields(JsonNode data,JsonNode expected,ObjectNode row) {
        if (expected==null || !expected.isObject()) {
            row.withArray("mismatches").add("invalid expectation");
            return;
        }
        for (var field : expected.properties()) {
            String path = field.getKey();
            JsonNode actual = data;
            if (!path.startsWith("$.")) actual = MissingNode.getInstance();
            else for (String key : path.substring(2).split("\\.",-1)) {
                if (key.isEmpty()) { actual = MissingNode.getInstance(); break; }
                actual = actual.path(key);
            }
            Sanitizer.compare(row,path,field.getValue(),actual);
        }
    }
}
