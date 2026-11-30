package app.exteraless.attach;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class GalleryOverlayTest {
    private static final Comparator<Row> ORDER = Comparator.comparingLong((Row row) -> row.date)
            .thenComparingInt(row -> row.id).reversed();

    @Test
    public void olderScanKeepsOpenTimeAdditionsInEitherArrivalOrder() {
        Row old = new Row(1, 100);
        Row existing = new Row(2, 200);
        Row sameSecond = new Row(3, 200);
        Row imported = new Row(4, 150);
        List<Row> page = Collections.singletonList(new Row(2, 200));
        List<Row> fresh = Arrays.asList(sameSecond, imported);
        List<Row> full = new ArrayList<>(Arrays.asList(existing, old));
        List<Row> expected = Arrays.asList(sameSecond, existing, imported, old);

        assertEquals(Arrays.asList(sameSecond, page.get(0), imported), merge(Collections.emptyList(), page, fresh));
        assertEquals(expected, merge(full, page, fresh));
        assertSame(full, merge(full, page, Collections.emptyList()));
        assertEquals(expected, merge(full, page, fresh));
        assertEquals(Arrays.asList(existing, old), full);
    }

    @Test
    public void fullScanWinsDuplicatesAndCanReplaceTheOverlay() {
        Row recent = new Row(7, 100);
        Row fresh = new Row(7, 101);
        Row newer = new Row(8, 101);
        Row fromFull = new Row(7, 102);

        List<Row> additions = merge(Collections.emptyList(), Collections.singletonList(recent), Arrays.asList(fresh, newer, fresh));
        assertEquals(Arrays.asList(newer, fresh), additions);
        List<Row> complete = Arrays.asList(fromFull, newer);
        assertSame(complete, merge(complete, Collections.singletonList(recent), additions));
    }

    @Test
    public void insertsBeforeBetweenAndAfterRowsWithoutRebuildingAlbum() {
        Row first = new Row(8, 400);
        Row middle = new Row(5, 300);
        Row last = new Row(3, 200);
        Row before = new Row(9, 400);
        Row sameGap = new Row(6, 300);
        Row sameGapEarlier = new Row(7, 350);
        Row after = new Row(2, 100);
        List<Row> full = Arrays.asList(first, middle, last);

        assertEquals(Arrays.asList(before, first, sameGapEarlier, sameGap, middle, last, after),
                merge(full, Arrays.asList(after, sameGapEarlier, sameGap), Collections.singletonList(before)));
    }

    private static List<Row> merge(List<Row> full, List<Row> recent, List<Row> fresh) {
        HashSet<Integer> ids = new HashSet<>();
        for (Row row : full) ids.add(row.id);
        return GalleryOverlay.merge(full, recent, fresh, row -> row.id, ids::contains, ORDER);
    }

    private static final class Row {
        final int id;
        final long date;

        Row(int id, long date) {
            this.id = id;
            this.date = date;
        }
    }
}
