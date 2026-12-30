package lab;

import com.fasterxml.jackson.databind.node.*;
import java.util.*;

final class Checks {
    static void boundaries(LocalApi api, ObjectNode report, com.fasterxml.jackson.databind.ObjectMapper json)
            throws Exception {
        var cases = report.putArray("boundaries");
        api.check("login",null,report.objectNode(),200,report.putObject("setup"));
        int pending = 0;
        try (var stream = new org.springframework.core.io.ClassPathResource("suite-bva.json").getInputStream()) {
            for (var item : json.readTree(stream)) {
                var row = cases.addObject().put("name",item.path("name").asText());
                int status = item.path("status").asInt();
                boolean unknown = status==404;
                api.check(unknown?"approve":"create",unknown?UUID.randomUUID().toString():null,
                    item.get("body"),status,row);
                if (status==201) pending++;
                ConcurrentSuite.verify(row,unknown?"UNKNOWN":status==201?"PENDING":"INVALID",pending,0);
            }
        }
    }

}
