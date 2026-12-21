package io.github.makkesamine.blaugrana.booking.admin;

import io.github.makkesamine.blaugrana.booking.queue.WaitingRoom;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** ADMIN only (see SecurityConfig). */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    public record Status(String status) {}
    public record Price(String zone, int amountCents) {}
    public record Queue(String mode) {}
    public record Closures(String preset, List<AdminService.Sector> closed) {}

    private final AdminService admin;
    private final WaitingRoom room;

    public AdminController(AdminService admin, WaitingRoom room) {
        this.admin = admin;
        this.room = room;
    }

    @GetMapping("/matches")
    Mono<List<AdminService.Sales>> matches() {
        return admin.matches().collectList();
    }

    @PostMapping("/matches")
    Mono<ResponseEntity<Map<String, Long>>> create(@RequestBody AdminService.NewMatch body) {
        return admin.create(body).map(id -> ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", id)));
    }

    @PutMapping("/matches/{id}/status")
    Mono<ResponseEntity<Void>> status(@PathVariable long id, @RequestBody Status body) {
        return admin.setStatus(id, body.status()).map(AdminController::done);
    }

    @PutMapping("/matches/{id}/price")
    Mono<ResponseEntity<Void>> price(@PathVariable long id, @RequestBody Price body) {
        return admin.setPrice(id, body.zone(), body.amountCents()).map(AdminController::done);
    }

    @PutMapping("/matches/{id}/queue")
    Mono<ResponseEntity<Void>> queue(@PathVariable long id, @RequestBody Queue body) {
        WaitingRoom.Mode mode;
        try {
            mode = WaitingRoom.Mode.valueOf(String.valueOf(body.mode()));
        } catch (IllegalArgumentException e) {
            return Mono.error(new AdminService.Refused("INVALID_MODE"));
        }
        return room.setMode(id, mode).map(AdminController::done);
    }

    @GetMapping("/matches/{id}/closures")
    Mono<Map<String, List<AdminService.Sector>>> closures(@PathVariable long id) {
        return Mono.zip(admin.sectors().collectList(), admin.closures(id).collectList())
                .map(t -> Map.of("sectors", t.getT1(), "closed", t.getT2()));
    }

    @PutMapping("/matches/{id}/closures")
    Mono<ResponseEntity<Void>> close(@PathVariable long id, @RequestBody Closures body) {
        Mono<List<AdminService.Sector>> wanted = body.preset() != null ? admin.preset(body.preset())
                : Mono.just(body.closed() == null ? List.of() : body.closed());
        return wanted.flatMap(w -> admin.setClosures(id, w)).thenReturn(ResponseEntity.noContent().build());
    }

    private static ResponseEntity<Void> done(boolean found) {
        return found ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    @ExceptionHandler(AdminService.Refused.class)
    ResponseEntity<Map<String, String>> refused(AdminService.Refused e) {
        return ResponseEntity.status(e.reason.equals("SEATS_IN_USE") ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST)
                .body(Map.of("error", e.reason));
    }
}
