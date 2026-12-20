package io.github.makkesamine.blaugrana.stadium;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The parameters of the stadium, read from the shared JSON file. */
public record StadiumSpec(double pitchLength, double pitchWidth, List<SectorGroup> sectors, List<Tier> tiers) {

    public record SectorGroup(String side, int count) {}

    public record Tier(
            String id,
            int level,
            int rows,
            double offset,
            double rowDepth,
            double baseHeight,
            double rise,
            double seatWidth,
            int aisleSeats,
            boolean premium,
            int accessibleRows,
            int accessiblePerSector) {}

    /** Loads the spec that is packaged with the library. */
    public static StadiumSpec loadDefault() {
        try (InputStream in = StadiumSpec.class.getResourceAsStream("/camp-nou.json")) {
            if (in == null) {
                throw new IllegalStateException("camp-nou.json is missing from the classpath");
            }
            return parse(in);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read camp-nou.json", e);
        }
    }

    public static StadiumSpec parse(InputStream in) {
        JsonNode root = JsonMapper.builder().build().readTree(in);
        List<SectorGroup> sectors = new ArrayList<>();
        for (JsonNode n : root.get("sectors")) {
            sectors.add(new SectorGroup(n.get("side").asString(), n.get("count").asInt()));
        }
        List<Tier> tiers = new ArrayList<>();
        for (JsonNode t : root.get("tiers")) {
            tiers.add(new Tier(
                    t.get("id").asString(),
                    t.get("level").asInt(),
                    t.get("rows").asInt(),
                    t.get("offset").asDouble(),
                    t.get("rowDepth").asDouble(),
                    t.get("baseHeight").asDouble(),
                    t.get("rise").asDouble(),
                    t.get("seatWidth").asDouble(),
                    t.get("aisleSeats").asInt(),
                    t.get("premium").asBoolean(),
                    t.get("accessibleRows").asInt(),
                    t.get("accessiblePerSector").asInt()));
        }
        JsonNode pitch = root.get("pitch");
        return new StadiumSpec(pitch.get("length").asDouble(), pitch.get("width").asDouble(), sectors, tiers);
    }
}
