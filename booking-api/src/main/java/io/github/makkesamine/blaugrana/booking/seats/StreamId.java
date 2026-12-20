package io.github.makkesamine.blaugrana.booking.seats;

/** A Redis stream id "milliseconds-sequence". Ids only grow, so they are the sequence numbers of the seat changes. */
public record StreamId(long ms, long seq) implements Comparable<StreamId> {

    public static final StreamId ZERO = new StreamId(0, 0);

    public static StreamId parse(String text) {
        if (text == null || text.isBlank()) return ZERO;
        String[] p = text.trim().split("-");
        try {
            return new StreamId(Long.parseLong(p[0]), p.length > 1 ? Long.parseLong(p[1]) : 0);
        } catch (NumberFormatException e) {
            return ZERO;
        }
    }

    @Override
    public int compareTo(StreamId o) {
        int c = Long.compare(ms, o.ms);
        return c != 0 ? c : Long.compare(seq, o.seq);
    }

    @Override
    public String toString() {
        return ms + "-" + seq;
    }
}
