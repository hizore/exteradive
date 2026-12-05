package app.exteraless.appearance;

import org.junit.Test;

import java.io.IOException;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ProfileGradientCatalogTest {
    @Test
    public void publishedFieldMatchesThePreviewRatherThanTheViewersTheme() throws IOException {
        // The bright second and third points are contrast-adjusted against the publisher's light text.
        GradientStops raw = GradientStops.decode("ec0340:100:100;04f145:950:200;ffffff:50:850", 0);
        GradientField preview = new GradientField(raw, 0xff111111, 0xffeeeeee);
        long userId = 5_123_456_789L;
        Map<Long, GradientStops> catalog = ProfileGradientCatalogData.parse(
                ProfileGradientCatalogData.exportEntry(userId, raw, 0xff111111, 0xffeeeeee));
        GradientStops restored = catalog.get(userId);
        assertNotEquals(raw, restored);
        for (int i = 0; i < raw.size(); i++) {
            assertEquals(raw.get(i).x(), restored.get(i).x());
            assertEquals(raw.get(i).y(), restored.get(i).y());
        }
        GradientField viewer = new GradientField(restored, 0xfffafafa, 0xff222222, true);
        for (int y = 0; y <= 20; y++) for (int x = 0; x <= 20; x++) {
            assertEquals(preview.sample(x / 20f, y / 20f), viewer.sample(x / 20f, y / 20f));
        }
    }

    @Test
    public void anEmptySnapshotRevokesAllPublishedGradients() throws IOException {
        assertTrue(ProfileGradientCatalogData.parse("{\"schema\":1,\"profiles\":{}}\n").isEmpty());
    }

    @Test
    public void rejectsDuplicateNonCanonicalAndUnboundedEntries() {
        String points = "112233:1:2;445566:3:4";
        assertInvalid("{\"schema\":1,\"profiles\":{\"1\":\"" + points + "\",\"1\":\"" + points + "\"}}");
        assertInvalid("{\"schema\":2,\"profiles\":{}}");
        assertInvalid("{\"schema\":1,\"profiles\":{\"-1\":\"" + points + "\"}}");
        assertInvalid("{\"schema\":1,\"profiles\":{\"9223372036854775808\":\"" + points + "\"}}");
        assertInvalid("{\"schema\":1,\"profiles\":{\"1\":\"aabbcc:01:2;445566:3:4\"}}");
        assertInvalid("{\"schema\":1,\"profiles\":{\"1\":\"112233:1:2;445566:1:2\"}}");
        assertInvalid("{\"schema\":1,\"profiles\":{},\"phone\":0}");
        assertInvalid(" ".repeat(ProfileGradientCatalogData.MAX_BYTES + 1));
    }

    private static void assertInvalid(String catalog) {
        assertThrows(IOException.class, () -> ProfileGradientCatalogData.parse(catalog));
    }
}
