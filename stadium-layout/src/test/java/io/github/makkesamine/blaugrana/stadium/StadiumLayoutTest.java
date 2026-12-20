package io.github.makkesamine.blaugrana.stadium;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class StadiumLayoutTest {

    private static StadiumSpec spec;
    private static List<Seat> seats;
    private static JsonNode vectors;

    @BeforeAll
    static void generate() throws Exception {
        spec = StadiumSpec.loadDefault();
        seats = StadiumLayout.generate(spec);
        try (InputStream in = StadiumLayoutTest.class.getResourceAsStream("/vectors.json")) {
            vectors = JsonMapper.builder().build().readTree(in);
        }
    }

    @Test
    void capacityIsAComputedResultCloseToTheTarget() {
        assertThat(seats).hasSize(vectors.get("total").asInt());
        assertThat(seats.size()).isBetween(100_000, 110_000);
    }

    @Test
    void countsPerTierAndSideMatchTheSharedVectors() {
        Map<String, Integer> perTier = new TreeMap<>();
        Map<String, Integer> perSide = new TreeMap<>();
        for (Seat s : seats) {
            perTier.merge(s.tier(), 1, Integer::sum);
            perSide.merge(s.side(), 1, Integer::sum);
        }
        vectors.get("perTier").properties().forEach(e -> assertThat(perTier.get(e.getKey())).isEqualTo(e.getValue().asInt()));
        vectors.get("perSide").properties().forEach(e -> assertThat(perSide.get(e.getKey())).isEqualTo(e.getValue().asInt()));
        assertThat(seats.stream().filter(Seat::accessible).count()).isEqualTo(vectors.get("accessible").asLong());
        assertThat(seats.stream().filter(Seat::premium).count()).isEqualTo(vectors.get("premium").asLong());
    }

    @Test
    void sampledSeatsMatchTheSharedVectorsToTheMicrometre() {
        for (JsonNode v : vectors.get("samples")) {
            Seat s = seats.get(v.get("index").asInt());
            assertThat(s.tier()).isEqualTo(v.get("tier").asString());
            assertThat(s.side()).isEqualTo(v.get("side").asString());
            assertThat(s.sector()).isEqualTo(v.get("sector").asInt());
            assertThat(s.row()).isEqualTo(v.get("row").asInt());
            assertThat(s.number()).isEqualTo(v.get("number").asInt());
            assertThat(s.zone()).isEqualTo(v.get("zone").asString());
            assertThat(s.accessible()).isEqualTo(v.get("accessible").asBoolean());
            assertThat(s.x()).isCloseTo(v.get("x").asDouble(), within(1e-6));
            assertThat(s.y()).isCloseTo(v.get("y").asDouble(), within(1e-6));
            assertThat(s.z()).isCloseTo(v.get("z").asDouble(), within(1e-6));
            assertThat(s.nx()).isCloseTo(v.get("nx").asDouble(), within(1e-6));
            assertThat(s.ny()).isCloseTo(v.get("ny").asDouble(), within(1e-6));
        }
    }

    @Test
    void noSeatKeyAppearsTwice() {
        Set<String> keys = new HashSet<>();
        for (Seat s : seats) {
            assertThat(keys.add(s.key())).as("duplicate key %s", s.key()).isTrue();
        }
    }

    @Test
    void noTwoSeatsShareTheSameCoordinates() {
        Set<String> spots = new HashSet<>();
        for (Seat s : seats) {
            String spot = Math.round(s.x() * 1e4) + "/" + Math.round(s.y() * 1e4) + "/" + Math.round(s.z() * 1e4);
            assertThat(spots.add(spot)).as("two seats at %s", spot).isTrue();
        }
    }

    @Test
    void everySeatIsAtItsRowDistanceFromThePitchEdgeAndFacesIt() {
        double hl = spec.pitchLength() / 2;
        double hw = spec.pitchWidth() / 2;
        for (Seat s : seats) {
            StadiumSpec.Tier tier = spec.tiers().stream().filter(t -> t.id().equals(s.tier())).findFirst().orElseThrow();
            double expected = tier.offset() + (s.row() - 1) * tier.rowDepth();
            double dx = Math.max(Math.abs(s.x()) - hl, 0);
            double dy = Math.max(Math.abs(s.y()) - hw, 0);
            double distance = (Math.abs(s.x()) <= hl) ? Math.abs(s.y()) - hw
                    : (Math.abs(s.y()) <= hw) ? Math.abs(s.x()) - hl : Math.hypot(dx, dy);
            assertThat(distance).isCloseTo(expected, within(1e-6));
            assertThat(Math.hypot(s.nx(), s.ny())).isCloseTo(1.0, within(1e-9));
        }
    }

    @Test
    void theStadiumIsSymmetricBetweenTheTwoEnds() {
        long north = seats.stream().filter(s -> s.side().equals("GOL_NORD")).count();
        long south = seats.stream().filter(s -> s.side().equals("GOL_SUD")).count();
        assertThat(north).isEqualTo(south);
    }

    @Test
    void rowsRiseTowardsTheBack() {
        for (StadiumSpec.Tier tier : spec.tiers()) {
            double previous = -1;
            for (int r = 1; r <= tier.rows(); r++) {
                double z = tier.baseHeight() + tier.rise() * (r - 1);
                assertThat(z).isGreaterThan(previous);
                previous = z;
            }
        }
    }
}
