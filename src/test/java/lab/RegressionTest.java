package lab;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties="spring.datasource.url=${TEST_DB:jdbc:h2:mem:history}")
class RegressionTest {
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;

    @ParameterizedTest
    @ValueSource(ints={1,2,3,4,5,6,7,8,9,10})
    void approval(int units) {
        var report = http.postForObject("/runs",Map.of("units",units),JsonNode.class);
        assertTrue(report.path("ok").asBoolean(), report.toString());
        var steps = report.get("steps");
        assertEquals(6,steps.size());
        assertEquals(409,steps.get(5).get("status").asInt());
        assertEquals(10-units,steps.get(5).at("/response/stock").asInt());
        assertEquals(steps.get(3).at("/response/id"),steps.get(5).at("/response/id"));
        assertFalse(steps.get(0).get("response").has("csrf"));
        assertEquals(17,report.path("boundaries").size());
        assertEquals(8,report.at("/concurrency/calls").size());
        assertEquals(1,report.at("/concurrency/summary/response/stock").asInt());
        assertEquals(9,report.at("/concurrency/summary/response/sold").asInt());
        assertTrue(report.at("/concurrency/ops").asDouble()>0);
        assertEquals(report,http.getForObject("/runs",JsonNode.class).get(0));
    }

    @ParameterizedTest
    @ValueSource(ints={-1,0,11,100})
    void invalid(int units) {
        int before = db.queryForObject("select count(*) from runs",Integer.class);
        assertEquals(400,http.postForEntity("/runs",Map.of("units",units),String.class)
            .getStatusCode().value());
        assertEquals(before,db.queryForObject("select count(*) from runs",Integer.class));
    }

    @ParameterizedTest
    @CsvSource({"50,2","95,4","99,4","25,1","100,4"})
    void percentile(int p,int value) {
        assertEquals(value,Timing.percentile(new long[]{1,2,3,4},p));
    }

    @ParameterizedTest
    @ValueSource(ints={1,2,4,8})
    void timing(int n) throws Exception {
        var s = Timing.measure(n,10);
        assertTrue(s.ops()>0 && s.p50ns()<=s.p95ns() && s.p95ns()<=s.p99ns());
    }

    @Test void fields() throws Exception {
        var data = json.readTree("{\"a\":{\"b\":5}}");
        assertTrue(Runs.matches(data,json.readTree("{\"$.a.b\":5}")));
        assertFalse(Runs.matches(data,json.readTree("{\"$.a.c\":5}")));
        assertFalse(Runs.matches(data,json.readTree("{\"$.a.b\":\"5\"}")));
    }

    @Test void offlineReport() {
        var run = http.postForObject("/runs",Map.of("units",3),JsonNode.class);
        var html = http.getForObject("/report/{time}",String.class,run.get("time").asText());
        assertTrue(html.contains("const offline = {"));
        assertTrue(html.contains("订单审批测试报告"));
        assertFalse(html.contains("<script src="));
        assertFalse(html.contains("JSESSIONID"));
        assertTrue(html.length()>900000);
    }

    @ParameterizedTest
    @ValueSource(strings={"localhost:18621","127.0.0.1:18621","[::1]:18621"})
    void local(String host) {
        assertTrue(LocalOnly.allowed(host,18621));
    }

    @ParameterizedTest
    @ValueSource(strings={"localhost.example:18621","127.1:18621","127.0.0.1:18622","[::2]:18621","localhost"})
    void rejectOtherHosts(String host) {
        assertFalse(LocalOnly.allowed(host,18621));
    }

    @ParameterizedTest
    @ValueSource(strings={"1","3.5","true","null","[]","{}"})
    void invalidTypes(String value) throws Exception {
        var body = json.createObjectNode();
        body.set("units",value.equals("1")?json.getNodeFactory().textNode("1"):json.readTree(value));
        assertEquals(400,http.postForEntity("/runs",body,String.class).getStatusCode().value());
    }

    @Test void sizeLimit() {
        assertEquals(413,http.postForEntity("/runs",Map.of("units","x".repeat(4097)),String.class)
            .getStatusCode().value());
    }

    @Test void escapedReport() throws Exception {
        var item = json.createObjectNode().put("time","fixture-escape");
        item.putArray("steps").addObject().put("name","</script>&\u2028\u2029");
        db.update("insert into runs(result) values (?)",item.toString());
        String html = http.getForObject("/report/fixture-escape",String.class);
        assertTrue(html.contains("\\u003c/script\\u003e\\u0026\\u2028\\u2029"));
    }

    @Test void malformedHistory() {
        db.update("insert into runs(result) values (?)","invalid");
        assertTrue(http.getForObject("/runs",JsonNode.class).isArray());
    }

    @Test void boundedHistory() {
        for (int i=0;i<31;i++)
            db.update("insert into runs(result) values (?)","{\"time\":\"row"+i+"\",\"steps\":[{}]}");
        var data = http.getForObject("/runs",JsonNode.class);
        assertEquals(30,data.size());
        assertEquals("row30",data.get(0).get("time").asText());
        assertEquals(404,http.getForEntity("/report/row0",String.class).getStatusCode().value());
    }

    @Test void strictFields() throws Exception {
        var data = json.readTree("{\"stock\":1}");
        assertFalse(Runs.matches(data,null));
        assertFalse(Runs.matches(data,json.createArrayNode()));
        assertFalse(Runs.matches(data,json.readTree("{\"$.stock.\":1}")));
        var row = json.createObjectNode();
        Runs.compareFields(data,json.readTree("{\"$.stock\":2,\"$.missing\":0}"),row);
        assertEquals(2,row.get("mismatches").size());
    }

    @Test void redaction() throws Exception {
        var data = json.readTree("{\"nested\":[{\"X-CSRF\":\"private\",\"token\":\"private\",\"Cookie\":\"private\",\"SECRET\":\"private\"}]}");
        assertFalse(Sanitizer.redact(data).toString().contains("private"));
        assertEquals("[REDACTED]",data.at("/nested/0/token").asText());
    }

    @Test void bounded() throws Exception {
        assertEquals(262144,LocalApi.bounded(new java.io.ByteArrayInputStream(new byte[262144])).length);
        assertThrows(java.io.IOException.class,()->LocalApi.bounded(new java.io.ByteArrayInputStream(new byte[262145])));
    }

    @Test void byId() {
        var run = http.postForObject("/runs",Map.of("units",3),JsonNode.class);
        assertTrue(run.path("id").asLong()>0);
        var res = http.getForEntity("/report/{id}",String.class,run.get("id").asLong());
        assertEquals(200,res.getStatusCode().value());
        assertEquals("nosniff",res.getHeaders().getFirst("X-Content-Type-Options"));
        assertEquals("no-store",res.getHeaders().getCacheControl());
        assertNotNull(res.getHeaders().getFirst("Content-Security-Policy"));
        assertEquals(403,run.at("/concurrency/isolation/status").asInt());
        assertEquals(4,run.at("/concurrency/sameOrder/calls").size());
    }

    @Test void interrupted() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class,()->Timing.measure(8,20));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test void limits() {
        assertThrows(IllegalArgumentException.class,()->Timing.measure(17,1));
        assertThrows(IllegalArgumentException.class,()->Timing.measure(1,0));
    }
}
