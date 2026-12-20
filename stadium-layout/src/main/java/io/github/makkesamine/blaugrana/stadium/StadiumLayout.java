package io.github.makkesamine.blaugrana.stadium;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Generates every seat from the parameters. A row is a loop around the pitch (straight sides joined
 * by quarter circles). All decisions (how many seats, which sector, which number) use integer
 * arithmetic or exactly rounded operations, so the TypeScript and Python versions give the same seats.
 */
public final class StadiumLayout {

    private StadiumLayout() {}

    public static List<Seat> generate(StadiumSpec spec) {
        double length = spec.pitchLength();
        double width = spec.pitchWidth();

        List<String> sectorSide = new ArrayList<>();
        List<Integer> sectorNumber = new ArrayList<>();
        Map<String, Integer> counters = new HashMap<>();
        for (StadiumSpec.SectorGroup group : spec.sectors()) {
            for (int c = 0; c < group.count(); c++) {
                int next = counters.merge(group.side(), 1, Integer::sum);
                sectorSide.add(group.side());
                sectorNumber.add(next);
            }
        }
        int sectorCount = sectorSide.size();

        List<Seat> seats = new ArrayList<>(110_000);
        for (StadiumSpec.Tier tier : spec.tiers()) {
            for (int r = 0; r < tier.rows(); r++) {
                double d = tier.offset() + r * tier.rowDepth();
                double perimeter = 2 * length + 2 * width + 2 * Math.PI * d;
                int n = (int) Math.floor(perimeter / tier.seatWidth());
                double step = perimeter / n;
                for (int k = 0; k < sectorCount; k++) {
                    int a = (k * n + sectorCount - 1) / sectorCount;
                    int b = ((k + 1) * n + sectorCount - 1) / sectorCount;
                    String side = sectorSide.get(k);
                    String group = side.equals("TRIBUNA") ? "TRIBUNA" : side.equals("LATERAL") ? "LATERAL" : "GOAL";
                    for (int i = a + tier.aisleSeats(); i < b; i++) {
                        int number = i - (a + tier.aisleSeats()) + 1;
                        double[] p = pointAt((i + 0.5) * step, d, length, width);
                        boolean accessible = (r + 1) <= tier.accessibleRows() && number <= tier.accessiblePerSector();
                        seats.add(new Seat(
                                seats.size(), tier.id(), side, sectorNumber.get(k), r + 1, number,
                                tier.id() + "_" + group, accessible, tier.premium(),
                                p[0], p[1], tier.baseHeight() + tier.rise() * r, p[2], p[3]));
                    }
                }
            }
        }
        return seats;
    }

    /** Position (x, y) and inward unit normal (nx, ny) at arc length s on the loop at offset d. */
    static double[] pointAt(double s, double d, double length, double width) {
        double hl = length / 2;
        double hw = width / 2;
        double q = Math.PI * d / 2;
        double[] segs = {hl, q, width, q, length, q, width, q, hl};
        int k = 0;
        double t = s;
        for (; k < segs.length; k++) {
            if (t < segs[k] || k == segs.length - 1) {
                break;
            }
            t -= segs[k];
        }
        switch (k) {
            case 0:
                return new double[] {t, -(hw + d), 0.0, 1.0};
            case 8:
                return new double[] {-hl + t, -(hw + d), 0.0, 1.0};
            case 1, 3, 5, 7: {
                double cx = k == 1 || k == 3 ? hl : -hl;
                double cy = k == 1 || k == 7 ? -hw : hw;
                double a0 = k == 1 ? -90.0 : k == 3 ? 0.0 : k == 5 ? 90.0 : 180.0;
                double phi = Math.toRadians(a0) + t / d;
                return new double[] {cx + d * Math.cos(phi), cy + d * Math.sin(phi), -Math.cos(phi), -Math.sin(phi)};
            }
            case 2:
                return new double[] {hl + d, -hw + t, -1.0, 0.0};
            case 4:
                return new double[] {hl - t, hw + d, 0.0, -1.0};
            default:
                return new double[] {-hl - d, hw - t, 1.0, 0.0};
        }
    }
}
