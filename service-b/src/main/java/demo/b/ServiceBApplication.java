package demo.b;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import io.opentelemetry.instrumentation.annotations.SpanAttribute;
import io.opentelemetry.instrumentation.annotations.WithSpan;

import java.util.Map;

@SpringBootApplication
@RestController
public class ServiceBApplication {
    private static final Logger log = LoggerFactory.getLogger(ServiceBApplication.class);

    public static void main(String[] args) { SpringApplication.run(ServiceBApplication.class, args); }

    @GetMapping("/hello")
    public Map<String, String> hello() {
        log.info("service-b /hello");
        return Map.of("service", "service-b", "message", "hello from B");
    }

    @GetMapping("/compute/{n}")
    public Map<String, Object> compute(@PathVariable int n) throws InterruptedException {
        log.info("service-b /compute/{}", n);
        Thread.sleep(50);
        return Map.of("service", "service-b", "n", n, "square", (long) n * n);
    }

    @GetMapping("/fail")
    public Map<String, String> fail() {
        log.warn("service-b /fail -> 500");
        throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "B failed on purpose");
    }

    @GetMapping("/inventory/{sku}")
    public Map<String, Object> inventory(@PathVariable String sku) throws InterruptedException {
        log.info("service-b /inventory/{}", sku);
        return Map.of("service", "service-b", "sku", sku, "inStock", checkStock(sku));
    }

    @WithSpan("check-stock")
    int checkStock(@SpanAttribute("inventory.sku") String sku) throws InterruptedException {
        Thread.sleep(30);
        return 42;
    }

    @GetMapping("/boom")
    public Map<String, String> boom() {
        log.error("service-b /boom -> unhandled exception");
        throw new IllegalStateException("B exploded: unhandled exception");
    }
}
