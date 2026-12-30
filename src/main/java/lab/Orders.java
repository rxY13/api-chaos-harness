package lab;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpSession;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/demo")
class Orders {
    static class Ledger {
        final String token = UUID.randomUUID().toString();
        final Map<String,Integer> pending = new HashMap<>();
        final Set<String> approved = new HashSet<>();
        int stock = 10, sold;
    }

    @PostMapping("/login")
    ResponseEntity<?> login(HttpSession session, jakarta.servlet.http.HttpServletRequest request) {
        request.changeSessionId();
        var ledger = new Ledger();
        session.setAttribute("ledger", ledger);
        return ResponseEntity.ok().header("X-Contract","v1").body(Map.of("csrf", ledger.token));
    }

    static boolean valid(JsonNode input) {
        var label = input.path("label");
        if (!label.isMissingNode() && (!label.isTextual() ||
            label.asText().codePoints().limit(17).count()>16 ||
            label.asText().codePoints().anyMatch(c -> Character.getType(c)==Character.FORMAT)))
            return false;
        return input.path("units").isInt() && input.size()==(label.isMissingNode()?1:2);
    }

    @PostMapping({"/orders","/orders/{id}/approve","/summary","/logout"})
    ResponseEntity<?> act(@PathVariable(required=false) String id, @RequestBody JsonNode input,
                          @RequestHeader("X-CSRF") String token, HttpSession session,
                          jakarta.servlet.http.HttpServletRequest request) {
        var ledger = (Ledger) session.getAttribute("ledger");
        if (ledger == null || !ledger.token.equals(token)) return ResponseEntity.status(403).build();
        synchronized (ledger) {
            if (request.getRequestURI().endsWith("/logout")) {
                session.invalidate();
                return result(200,"","",ledger);
            }
            if (request.getRequestURI().endsWith("/summary")) return result(200,"","",ledger);
            if (id == null) {
                int units = input.path("units").asInt();
                if (!valid(input) || units < 1 || units > ledger.stock)
                    return result(422, "", "INVALID", ledger);
                if (ledger.pending.size()+ledger.approved.size()>=100) return result(409,"","INVALID",ledger);
                id = UUID.randomUUID().toString();
                ledger.pending.put(id, units);
                return result(201, id, "PENDING", ledger);
            }
            if (ledger.approved.contains(id)) return result(409, id, "APPROVED", ledger);
            Integer units = ledger.pending.get(id);
            if (units == null) return result(404, "", "UNKNOWN", ledger);
            if (units > ledger.stock) return result(409, id, "PENDING", ledger);
            ledger.pending.remove(id);
            ledger.stock -= units;
            ledger.sold += units;
            ledger.approved.add(id);
            return result(200, id, "APPROVED", ledger);
        }
    }

    private ResponseEntity<?> result(int code, String id, String state, Ledger ledger) {
        return ResponseEntity.status(code).header("X-Contract","v1")
            .body(Map.of("id", id, "state", state, "stock", ledger.stock,
                         "approved", ledger.approved.size(),"sold",ledger.sold,"pending",ledger.pending.size()));
    }
}
