package lab;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
record Reports(Runs runs, ObjectMapper json) {
    private static final String CHART = chart();

    private static String chart() {
        try {
            return asset("echarts.min.js").replaceAll("(?i)</script","<\\\\/script")
                .replace("<!--","<\\\\!--");
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @GetMapping(value="/report/{time}", produces="text/html;charset=UTF-8")
    ResponseEntity<String> export(@PathVariable String time) throws Exception {
        var item = runs.find(time);
        if (item!=null) {
            var data = json.writeValueAsString(item)
                .replace("<","\\u003c").replace(">","\\u003e").replace("&","\\u0026").replace("\u2028","\\u2028").replace("\u2029","\\u2029");
            var html = asset("index.html")
                .replace("const offline = null;", "const offline = " + data + ";")
                .replace("<script src=\"echarts.min.js\"></script>",
                    "<script>" + CHART + "</script>");
            return ResponseEntity.ok()
                .header("X-Content-Type-Options","nosniff")
                .header("Cache-Control","no-store")
                .header("Content-Security-Policy","default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:")
                .header("Content-Disposition","attachment; filename=approval-report.html")
                .body(html);
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static String asset(String name) throws Exception {
        return new ClassPathResource("static/" + name).getContentAsString(StandardCharsets.UTF_8);
    }
}
