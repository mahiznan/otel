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

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.instrumentation.annotations.SpanAttribute;
import io.opentelemetry.instrumentation.annotations.WithSpan;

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

    /** Custom span + attributes + events: gateway -> A (price-order span) -> B inventory */
    @GetMapping("/order/{id}")
    public Map<String, Object> order(@PathVariable String id, @RequestParam(defaultValue = "3") int items)
            throws InterruptedException {
        Span span = Span.current();                       // the SERVER span created by the agent
        span.setAttribute("order.id", id);
        span.setAttribute("order.items", items);
        span.addEvent("order.received");
        log.info("service-a /order/{} items={}", id, items);
        double total = price(id, items);
        span.addEvent("order.priced", Attributes.of(AttributeKey.doubleKey("order.total"), total));
        Map<?, ?> stock = client.get().uri("/inventory/sku-" + id).retrieve().body(Map.class);
        return Map.of("service", "service-a", "orderId", id, "total", total, "stock", stock);
    }

    /** @WithSpan makes the agent create a child span named "price-order" */
    @WithSpan("price-order")
    double price(@SpanAttribute("order.id") String id, @SpanAttribute("order.items") int items)
            throws InterruptedException {
        Thread.sleep(120);
        return items * 9.99;
    }

    /** Unhandled exception: the agent records it as an exception event (stack trace) on the span */
    @GetMapping("/boom")
    public Map<String, String> boom() {
        log.error("service-a /boom -> unhandled exception");
        throw new IllegalStateException("A exploded: unhandled exception");
    }

    /** B throws an unhandled exception; A's RestClient raises and A does not catch it either */
    @GetMapping("/call-b-boom")
    public Map<String, Object> callBBoom() {
        log.info("service-a /call-b-boom -> B /boom");
        return Map.of("downstream", client.get().uri("/boom").retrieve().body(Map.class));
    }
}
