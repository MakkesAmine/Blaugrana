package io.github.makkesamine.blaugrana.stadium;

/** One seat of the stadium. Coordinates are in metres; (0, 0) is the centre of the pitch, z is the height. */
public record Seat(
        int index,
        String tier,
        String side,
        int sector,
        int row,
        int number,
        String zone,
        boolean accessible,
        boolean premium,
        double x,
        double y,
        double z,
        double nx,
        double ny) {

    /** The natural key that must be unique: tier, side, sector, row, number. */
    public String key() {
        return tier + "/" + side + "/" + sector + "/" + row + "/" + number;
    }
}
