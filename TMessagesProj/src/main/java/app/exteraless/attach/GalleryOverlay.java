package app.exteraless.attach;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.RandomAccess;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;

/** Merges a few new rows into a sorted snapshot without copying or editing the full album. */
public final class GalleryOverlay<T> extends AbstractList<T> implements RandomAccess {
    private final List<T> album;
    private final List<T> additions;
    private final int[] positions;

    public static <T> List<T> merge(List<T> album, List<T> recent, List<T> fresh, ToIntFunction<T> id,
                                    IntPredicate inAlbum, Comparator<? super T> order) {
        if (recent.isEmpty() && fresh.isEmpty()) return album;
        ArrayList<T> additions = new ArrayList<>(recent.size() + fresh.size());
        HashSet<Integer> ids = new HashSet<>();
        // The complete album wins for existing rows; the latest page wins among additions.
        addMissing(additions, ids, fresh, id, inAlbum);
        addMissing(additions, ids, recent, id, inAlbum);
        if (additions.isEmpty()) return album;
        additions.sort(order);
        return album.isEmpty() ? additions : new GalleryOverlay<>(album, additions, order);
    }

    private static <T> void addMissing(List<T> additions, HashSet<Integer> ids, List<T> page,
                                       ToIntFunction<T> id, IntPredicate inAlbum) {
        for (T entry : page) {
            int key = id.applyAsInt(entry);
            if (!inAlbum.test(key) && ids.add(key)) additions.add(entry);
        }
    }

    private GalleryOverlay(List<T> album, List<T> additions, Comparator<? super T> order) {
        this.album = album;
        this.additions = additions;
        positions = new int[additions.size()];
        // Both inputs are sorted, and the additions are not already in the album.
        for (int i = 0; i < positions.length; i++) {
            int index = Collections.binarySearch(album, additions.get(i), order);
            positions[i] = (index < 0 ? ~index : index) + i;
        }
    }

    @Override
    public T get(int index) {
        int match = Arrays.binarySearch(positions, index);
        return match >= 0 ? additions.get(match) : album.get(index - ~match);
    }

    @Override
    public int size() {
        return album.size() + positions.length;
    }
}
