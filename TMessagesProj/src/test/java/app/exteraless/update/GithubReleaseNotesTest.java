package app.exteraless.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class GithubReleaseNotesTest {
    @Test
    public void prefersTheChangesAndLeavesOutBuildDetails() {
        assertEquals(List.of("Мягкий переход к профилю.", "Новые цвета в меню обновлений.", "Плавнее диктовка."), GithubReleaseNotes.summarize("""
                # ExteraDive 13.4.4 (1291)
                Подробности релиза.

                ## Что изменилось ##
                - **Мягкий** переход к профилю.
                ### Сборки
                - Диагностический APK.
                ### Интерфейс
                - Новые цвета в меню обновлений.
                - Плавнее диктовка.

                ## Сборки
                Пакет `org.divelite.messenger`, код сборки `1291`.
                | APK | SHA-256 |
                | --- | --- |
                | [ARM64](https://github.com/example/build.apk) | `d8e8fca2dc0f896fd7cb4cb0031ba24900000000` |
                """));
    }

    @Test
    public void githubGeneratedNotesKeepOnlyWhatChanged() {
        assertEquals(List.of("Fix camera preview", "Improve night theme", "Keep build versions visible"), GithubReleaseNotes.summarize("""
                ## What's Changed
                * Fix camera preview by @dev in https://github.com/owner/repo/pull/12
                + [Improve night theme](https://github.com/owner/repo/pull/13)
                - [x] Keep _build versions_ visible

                ## New Contributors
                * @dev made their first contribution

                **Full Changelog**: https://github.com/owner/repo/compare/old...new
                """));
    }

    @Test
    public void flattensMarkupWithoutAddingLinksOrControls() {
        assertEquals(List.of("Version 13.4.4 landed 📦.", "Show user settings."), GithubReleaseNotes.summarize("""
                <!-- hidden -->
                ![badge](https://example.org/badge)
                ```sh
                - echo should not appear
                ```
                1. <b>Version</b> `13.4.4` landed \u202E📦.
                2. Show [user settings](https://example.org/settings).
                3. SHA-256: 0123456789012345678901234567890123456789
                """));
    }

    @Test
    public void acceptsPlainProseAndHasAnEmptyFallbackForTechnicalOnlyReleases() {
        assertEquals(List.of("Profile animations are smoother."), GithubReleaseNotes.summarize("\nProfile animations are smoother.\r\n"));
        assertTrue(GithubReleaseNotes.summarize("## Downloads\n - [APK](https://example.org/build.apk)\n## Installation\nInstall the APK.\n").isEmpty());
        assertTrue(GithubReleaseNotes.summarize("APK: ARM64\nhttps://example.org/build.apk\n").isEmpty());
        assertTrue(GithubReleaseNotes.summarize("").isEmpty());
    }

    @Test
    public void deduplicatesAndCapsLengthAndItemCountWithoutSplittingEmoji() {
        List<String> items = GithubReleaseNotes.summarize("- " + "📦".repeat(300) + "\n- Same\n- Same\n- Two\n- Three\n- Four\n- Five\n");
        assertEquals(5, items.size());
        assertEquals(List.of("Same", "Two", "Three", "Four"), items.subList(1, 5));
        assertEquals(156, items.get(0).codePointCount(0, items.get(0).length()));
        assertTrue(items.get(0).endsWith("📦…"));
        assertFalse(items.get(0).contains("\ufffd"));
    }
}
