package app.exteraless.appearance;

import java.util.Arrays;

/** Immutable local gradient. Coordinates are fractions of the screen, independent of its size. */
public final class GradientStops {
    static final int SCALE = 1000, MAX = 4;
    public static final GradientStops AUTO = new GradientStops();
    record Point(int color, int x, int y) {}
    private final Point[] points;

    private GradientStops(Point... points) { this.points = points; }

    static GradientStops legacy(int seed) {
        return seed == 0 ? AUTO : new GradientStops(new Point(seed | 0xff000000, 0, 0));
    }

    public static GradientStops fromAvatarColors(int upper, int lower, boolean rtl) {
        if (upper == 0) return legacy(lower);
        if (lower == 0 || upper == lower) return legacy(upper);
        return new GradientStops(new Point(upper, rtl ? SCALE : 0, 0), new Point(lower, rtl ? 0 : SCALE, SCALE));
    }

    GradientStops editable(int fallback, int base, int ink, boolean rtl) {
        if (size() >= 2) return this;
        int first = size() == 0 ? fallback : seed();
        int second = BackdropTint.tones(first, base, ink)[3];
        return new GradientStops(new Point(first, rtl ? SCALE : 0, 0), new Point(second, rtl ? 0 : SCALE, SCALE));
    }

    int size() { return points.length; }
    Point get(int i) { return points[i]; }
    public int seed() { return size() == 0 ? 0 : points[0].color; }

    private GradientStops replace(int index, Point p) {
        if (points[index].equals(p)) return this;
        Point[] next = points.clone();
        next[index] = p;
        return new GradientStops(next);
    }

    GradientStops color(int index, int argb) {
        return replace(index, new Point(argb | 0xff000000, points[index].x, points[index].y));
    }

    GradientStops withColors(int[] colors) {
        Point[] next = points.clone();
        for (int i = 0; i < next.length; i++) {
            next[i] = new Point(colors[i] | 0xff000000, points[i].x, points[i].y);
        }
        return new GradientStops(next);
    }

    GradientStops move(int index, int x, int y) {
        x = Math.max(0, Math.min(SCALE, x));
        y = Math.max(0, Math.min(SCALE, y));
        for (int i = 0; i < size(); i++) {
            if (i != index && points[i].x == x && points[i].y == y) return this;
        }
        return replace(index, new Point(points[index].color, x, y));
    }

    GradientStops add(int color) {
        if (size() >= MAX) return this;
        int best = -1, bx = 0, by = 0;
        for (int y = 200; y <= 800; y += 300) for (int x = 200; x <= 800; x += 300) {
            int nearest = Integer.MAX_VALUE;
            for (Point p : points) nearest = Math.min(nearest, (x - p.x) * (x - p.x) + (y - p.y) * (y - p.y));
            if (nearest > best) { best = nearest; bx = x; by = y; }
        }
        Point[] next = Arrays.copyOf(points, size() + 1);
        next[size()] = new Point(color | 0xff000000, bx, by);
        return new GradientStops(next);
    }

    GradientStops remove(int index) {
        if (size() <= 2) return this;
        Point[] next = new Point[size() - 1];
        System.arraycopy(points, 0, next, 0, index);
        System.arraycopy(points, index + 1, next, index, next.length - index);
        return new GradientStops(next);
    }

    String encode() {
        StringBuilder data = new StringBuilder();
        for (Point p : points) {
            if (data.length() != 0) data.append(';');
            data.append(Integer.toHexString(p.color).substring(2)).append(':').append(p.x).append(':').append(p.y);
        }
        return data.toString();
    }

    static GradientStops decode(String data, int legacySeed) {
        if (data != null && data.length() <= 80) {
            String[] rows = data.split(";", -1);
            if (rows.length >= 2 && rows.length <= MAX) try {
                Point[] points = new Point[rows.length];
                for (int i = 0; i < rows.length; i++) {
                    String[] v = rows[i].split(":", -1);
                    if (v.length != 3 || !v[0].matches("[0-9a-fA-F]{6}")) return legacy(legacySeed);
                    int x = Integer.parseInt(v[1]), y = Integer.parseInt(v[2]);
                    if (x < 0 || x > SCALE || y < 0 || y > SCALE) return legacy(legacySeed);
                    for (int j = 0; j < i; j++) if (points[j].x == x && points[j].y == y) return legacy(legacySeed);
                    points[i] = new Point(0xff000000 | Integer.parseInt(v[0], 16), x, y);
                }
                return new GradientStops(points);
            } catch (NumberFormatException ignored) { }
        }
        return legacy(legacySeed);
    }

    @Override public boolean equals(Object obj) { return this == obj || obj instanceof GradientStops other && Arrays.equals(points, other.points); }
    @Override public int hashCode() { return Arrays.hashCode(points); }
}
