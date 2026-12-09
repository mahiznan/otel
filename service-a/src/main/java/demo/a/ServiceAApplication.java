package demo.a;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@SpringBootApplication
@RestController
public class ServiceAApplication {
    private static final Logger log = LoggerFactory.getLogger(ServiceAApplication.class);

    public static void main(String[] args) { SpringApplication.run(ServiceAApplication.class, args); }

    private final RestClient client;

    public ServiceAApplication(@Value("${service-b.url}") String url) {
        this.client = RestClient.builder().baseUrl(url).build();
    }

    @GetMapping("/fast")
    public Map<String, String> fast() {
        log.info("service-a /fast");
        return Map.of("service", "service-a", "message", "fast");
    }

    @GetMapping("/slow")
    public Map<String, String> slow(@RequestParam(defaultValue = "1500") long ms) throws InterruptedException {
        log.info("service-a /slow ms={}", ms);
        Thread.sleep(ms);
        return Map.of("service", "service-a", "message", "slow", "sleptMs", String.valueOf(ms));
    }

    @GetMapping("/error")
    public Map<String, String> error() {
        log.warn("service-a /error -> 500");
        throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "A failed on purpose");
    }

    /** gateway -> A -> B */
    @GetMapping("/call-b")
    public Map<String, Object> callB() {
        log.info("service-a /call-b -> B /hello");
        Map<?, ?> b = client.get().uri("/hello").retrieve().body(Map.class);
        return Map.of("service", "service-a", "downstream", b);
    }

    /** gateway -> A -> B, two sequential calls (shows sibling spans later) */
    @GetMapping("/call-b-twice")
    public Map<String, Object> callBTwice() {
        log.info("service-a /call-b-twice");
        Map<?, ?> r1 = client.get().uri("/hello").retrieve().body(Map.class);
        Map<?, ?> r2 = client.get().uri("/compute/12").retrieve().body(Map.class);
        return Map.of("service", "service-a", "first", r1, "second", r2);
    }

    /** gateway -> A -> B(fail): downstream error propagates as 500 */
    @GetMapping("/call-b-fail")
    public Map<String, Object> callBFail() {
        log.info("service-a /call-b-fail -> B /fail");
        return Map.of("downstream", client.get().uri("/fail").retrieve().body(Map.class));
    }
}
