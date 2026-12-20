package io.github.makkesamine.blaugrana.booking.seats;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Public: seat availability is not secret, and a browser's EventSource cannot send a login header. */
@RestController
public class SeatController {

    private final SeatFeedService feed;

    public SeatController(SeatFeedService feed) {
        this.feed = feed;
    }

    /** Binary: 2 bits per seat. Headers give the sequence number and the seat count. Gzip is applied by the server. */
    @GetMapping(value = "/api/matches/{matchId}/seats/snapshot", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    Mono<ResponseEntity<byte[]>> snapshot(@PathVariable long matchId) {
        return feed.snapshot(matchId).map(s -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Seq", s.seq().toString()).header("X-Seats", Integer.toString(feed.seatCount())).body(s.state()));
    }

    @GetMapping(value = "/api/matches/{matchId}/seats/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    Flux<ServerSentEvent<String>> stream(@PathVariable long matchId,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
            @RequestParam(value = "since", required = false) String since) {
        return feed.stream(matchId, lastEventId != null ? lastEventId : since);
    }
}
