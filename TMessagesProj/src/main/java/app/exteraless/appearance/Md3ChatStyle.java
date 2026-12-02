package app.exteraless.appearance;

/** Shape and tonal roles for the expressive chat. All radii are in dp. */
public final class Md3ChatStyle {
    public static final int BUBBLE_RADIUS = 22;
    public static final int JOIN_RADIUS = 4;
    public static final int END_RADIUS = 10;
    public static final int FIELD_RADIUS = 16;
    public static final int BUTTON_RADIUS = 12;

    private Md3ChatStyle() {}

    /** Corners in Path.addRoundRect order. Only the sender-facing edge joins a run of messages. */
    public static void bubbleCorners(float[] radii, boolean outgoing, boolean joinsTop, boolean joinsBottom,
                                     boolean hasButtons, float outer, float join, float end) {
        float top = joinsTop ? join : outer;
        float bottom = joinsBottom || hasButtons ? join : end;
        float oppositeBottom = hasButtons ? join : outer;
        radii[0] = radii[1] = outgoing ? outer : top;
        radii[2] = radii[3] = outgoing ? top : outer;
        radii[4] = radii[5] = outgoing ? bottom : oppositeBottom;
        radii[6] = radii[7] = outgoing ? oppositeBottom : bottom;
    }

    /** A tonal fill changes RGB only. The theme/glass provider still owns the surface alpha. */
    public static int tonalSurface(int surface, int accent, int percent) {
        return (surface & 0xff000000) | channel(surface, accent, 16, percent) << 16
                | channel(surface, accent, 8, percent) << 8 | channel(surface, accent, 0, percent);
    }

    public static int bubbleSurface(int surface, int accent, boolean outgoing) {
        return tonalSurface(surface, accent, outgoing ? 16 : 7);
    }

    /** Telegram uses zero for a missing stop, including the optional fourth animated colour. */
    public static int outgoingGradientStop(int color, int accent) {
        return color == 0 ? 0 : bubbleSurface(color, accent, true);
    }

    private static int channel(int surface, int accent, int shift, int percent) {
        return (((surface >> shift) & 255) * (100 - percent) + ((accent >> shift) & 255) * percent + 50) / 100;
    }
}
