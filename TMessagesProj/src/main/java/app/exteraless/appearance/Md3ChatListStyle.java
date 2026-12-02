package app.exteraless.appearance;

import android.graphics.Path;

import java.util.Arrays;

/** Connected list items: the archive stands alone, pins and conversations form separate runs. */
public final class Md3ChatListStyle {
    private Md3ChatListStyle() {}

    public enum Group {
        NONE(0f), CHATS(.085f), PINNED(.17f), ARCHIVE(.12f);

        final float tone;
        Group(float tone) { this.tone = tone; }
    }

    public enum Shape {
        NONE(false, false), SINGLE(true, true), FIRST(true, false), MIDDLE(false, false), LAST(false, true);

        public final boolean outerTop, outerBottom;
        Shape(boolean top, boolean bottom) { outerTop = top; outerBottom = bottom; }
    }

    public static Shape shape(Group before, Group current, Group after) {
        if (current == Group.NONE) return Shape.NONE;
        if (current == Group.ARCHIVE) return Shape.SINGLE;
        if (before != current) return after == current ? Shape.FIRST : Shape.SINGLE;
        return after == current ? Shape.MIDDLE : Shape.LAST;
    }

    /** Only draw a tint over the actual list background; a transparent theme must stay transparent. */
    public static int stateLayer(int surface, int accent, Group group, float selection) {
        if (group == Group.NONE) return 0;
        float tone = group.tone + (.32f - group.tone) * selection;
        int alpha = Math.round((surface >>> 24) / 255f * (accent >>> 24) * tone);
        return (alpha << 24) | (accent & 0x00ffffff);
    }

    /** The fill, press ripple and swipe reveal share this cell-local outline. */
    public static final class Outline {
        private final Path path = new Path();
        private final float[] radii = new float[8];
        private Shape shape;
        private int width, height;
        private float density;

        public Path get(Shape shape, int width, int height, float density) {
            if (shape != this.shape || width != this.width || height != this.height || density != this.density) {
                this.shape = shape;
                this.width = width;
                this.height = height;
                this.density = density;
                float inset = 6 * density;
                float top = (shape.outerTop ? 3 : 1) * density;
                float bottom = height - (shape.outerBottom ? 3 : 1) * density;
                Arrays.fill(radii, 0, 4, (shape.outerTop ? 24 : 5) * density);
                Arrays.fill(radii, 4, 8, (shape.outerBottom ? 24 : 5) * density);
                path.rewind();
                if (shape != Shape.NONE && width > 2 * inset && bottom > top) {
                    path.addRoundRect(inset, top, width - inset, bottom, radii, Path.Direction.CW);
                }
            }
            return path;
        }
    }
}
