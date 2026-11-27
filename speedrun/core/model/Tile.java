package speedrun.core.model;

import java.util.Objects;

/** A world tile, kept free of RuneLite's WorldPoint so the core compiles on its own. */
public final class Tile {
    public final int x;
    public final int y;
    public final int plane;

    public Tile(int x, int y, int plane) {
        this.x = x;
        this.y = y;
        this.plane = plane;
    }

    /** Chebyshev distance on the same plane; Integer.MAX_VALUE across planes. */
    public int distanceTo(Tile o) {
        if (o == null || o.plane != plane) return Integer.MAX_VALUE;
        return Math.max(Math.abs(o.x - x), Math.abs(o.y - y));
    }

    /** The 64x64 region id, as RuneLite's WorldPoint.getRegionID(). */
    public int regionId() {
        return ((x >> 6) << 8) | (y >> 6);
    }

    /** Parses "3208,3214,0" or "3208, 3214" (plane 0). Returns null when malformed. */
    public static Tile parse(String s) {
        if (s == null) return null;
        String[] p = s.replace("(", "").replace(")", "").split("\\s*,\\s*");
        try {
            if (p.length == 2) return new Tile(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), 0);
            if (p.length == 3) {
                return new Tile(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()));
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
        return null;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Tile)) return false;
        Tile t = (Tile) o;
        return t.x == x && t.y == y && t.plane == plane;
    }

    @Override
    public int hashCode() {
        return Objects.hash(x, y, plane);
    }

    @Override
    public String toString() {
        return x + "," + y + "," + plane;
    }
}
