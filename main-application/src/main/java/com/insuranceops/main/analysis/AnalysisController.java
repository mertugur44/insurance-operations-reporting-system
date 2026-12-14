package com.insuranceops.main.analysis;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static com.insuranceops.main.analysis.AnalysisOutput.*;

@Profile("oracle")
@RestController
@RequestMapping("/api/analysis")
final class AnalysisController {
    private final AnalysisOrchestrator analysis;
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> new Thread(task, "insurance-analysis"));

    AnalysisController(AnalysisOrchestrator analysis) {
        this.analysis = analysis;
    }

    @GetMapping("/status")
    ResponseEntity<Map<String, Boolean>> status() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("available", analysis.available()));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<SseEmitter> run(@RequestBody AnalysisOrchestrator.Request request) {
        var emitter = new SseEmitter(AnalysisModel.EXECUTION_TIMEOUT.plusSeconds(5).toMillis());
        var closed = new AtomicBoolean();
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> closed.set(true));
        emitter.onError(error -> closed.set(true));
        try {
            workers.execute(() -> {
                try {
                    var result = analysis.run(request, step -> send(emitter, closed, "step", step));
                    send(emitter, closed, "result", result);
                } catch (ClientClosed ignored) {
                    // The client is gone. Stop before starting another model or tool call.
                } finally {
                    emitter.complete();
                }
            });
        } catch (RejectedExecutionException busy) {
            send(emitter, closed, "result", Result.status(Status.BUSY, null));
            emitter.complete();
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(emitter);
    }

    private static void send(SseEmitter emitter, AtomicBoolean closed, String name, Object value) {
        if (closed.get()) throw new ClientClosed();
        try {
            emitter.send(SseEmitter.event().name(name).data(value, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException disconnected) {
            closed.set(true);
            throw new ClientClosed();
        }
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
    }

    static final class ClientClosed extends RuntimeException {}
}
