package app.exteraless.update;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A short, plain-text preview, not a Markdown renderer. */
final class GithubReleaseNotes {
    private static final int MAX_SOURCE = 16_384;
    private static final int MAX_ITEMS = 5;
    private static final int MAX_ITEM_LENGTH = 156;
    private static final int HEADING_FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern HEADING = Pattern.compile("^(#{1,6})[ \\t]+(.+)$");
    private static final Pattern HEADING_END = Pattern.compile("[ \\t]+#+$");
    private static final Pattern CHANGES = Pattern.compile("^(?:what(?:['’]s| is) (?:new|changed)|(?:release )?notes|changes|change ?log|highlights|что (?:нового|изменилось)|изменения|список изменений)(?:$|[\\s:—–-]).*", HEADING_FLAGS);
    private static final Pattern TECHNICAL = Pattern.compile("^(?:apks?|builds?|downloads?|assets?|checksums?|installation|installing|sha[- ]?256|new contributors|full changelog|сборк[аи]|скачивание|скачать|загрузки|установка|контрольные суммы|новые участники|полный список изменений)(?:$|[\\s:—–-]).*", HEADING_FLAGS);
    private static final Pattern BULLET = Pattern.compile("^(?:[-+*•]|[0-9]{1,3}[.)])\\s+(?:\\[[ xX]\\]\\s+)?");
    private static final Pattern LAYOUT = Pattern.compile("^[-_=*~\\s|:]+$|\\s\\|\\s");
    private static final Pattern METADATA = Pattern.compile("^(?:full changelog|полный список изменений|sha[- ]?256|apk(?:s)?\\s*[:(]|пакет(?: приложения)?\\s+org\\.|package:?\\s+org\\.).*", HEADING_FLAGS);
    private static final Pattern COMMENT = Pattern.compile("<!--.*?(?:-->|\\z)", Pattern.DOTALL);
    private static final Pattern IMAGE = Pattern.compile("!\\[[^\\]\\r\\n]*]\\([^)]*\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\[\\]]+)](?:\\([^)]*\\)|\\[[^\\]]*])");
    private static final Pattern ATTRIBUTION = Pattern.compile("\\s+by @[-\\w]+ in https?://\\S+\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML = Pattern.compile("</?[a-zA-Z][^<>]*>|<https?://[^<>]*>");
    private static final Pattern URL = Pattern.compile("(?:https?://|www\\.)\\S+", Pattern.CASE_INSENSITIVE);
    private static final Pattern EMPHASIS = Pattern.compile("(?<![\\p{L}\\p{N}])([*_])([^*_]+)\\1(?![\\p{L}\\p{N}])");
    private static final Pattern SPACES = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern CONTROLS = Pattern.compile("[\\p{Cc}\\p{Cs}\\u061c\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\ufeff]");
    private static final Pattern HASH = Pattern.compile("(?i)\\b[0-9a-f]{40,64}\\b");

    private GithubReleaseNotes() {
    }

    static List<String> summarize(String body) {
        String source = body.substring(0, Math.min(body.length(), MAX_SOURCE));
        Summary general = new Summary();
        Summary changes = new Summary();
        int changesDepth = 0;
        int ignoredDepth = 0;
        String fence = null;
        for (String raw : COMMENT.matcher(source).replaceAll("").split("\\r\\n|[\\r\\n\\u0085\\u2028\\u2029]")) {
            String line = raw.trim();
            if (fence != null) {
                if (line.startsWith(fence)) {
                    fence = null;
                }
                continue;
            }
            if (line.startsWith("```") || line.startsWith("~~~")) {
                fence = line.substring(0, 3);
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            if (heading.matches()) {
                int level = heading.group(1).length();
                if (level <= changesDepth) changesDepth = 0;
                if (level <= ignoredDepth) ignoredDepth = 0;
                if (ignoredDepth == 0) {
                    String title = plainText(HEADING_END.matcher(heading.group(2)).replaceFirst(""));
                    if (TECHNICAL.matcher(title).matches()) ignoredDepth = level;
                    else if (CHANGES.matcher(title).matches()) changesDepth = level;
                }
                continue;
            }
            if (ignoredDepth != 0 || line.isEmpty() || line.startsWith("|") || LAYOUT.matcher(line).find()) {
                continue;
            }
            Matcher bullet = BULLET.matcher(line);
            boolean listItem = bullet.find();
            String text = plainText(listItem ? line.substring(bullet.end()) : line);
            if (text.isEmpty() || METADATA.matcher(text).matches() || HASH.matcher(text).find()) {
                continue;
            }
            (changesDepth != 0 ? changes : general).add(text, listItem);
        }
        return Collections.unmodifiableList(changes.items.isEmpty() ? general.items : changes.items);
    }

    private static String plainText(String line) {
        line = ATTRIBUTION.matcher(line).replaceFirst("");
        line = IMAGE.matcher(line).replaceAll("");
        line = LINK.matcher(line).replaceAll("$1");
        line = HTML.matcher(line).replaceAll("");
        line = URL.matcher(line).replaceAll("");
        line = EMPHASIS.matcher(line.replace("**", "").replace("__", "").replace("~~", "").replace("`", "")).replaceAll("$2");
        return CONTROLS.matcher(SPACES.matcher(line).replaceAll(" ")).replaceAll("").trim();
    }

    private static String shorten(String text) {
        if (text.codePointCount(0, text.length()) <= MAX_ITEM_LENGTH) {
            return text;
        }
        int end = text.offsetByCodePoints(0, MAX_ITEM_LENGTH - 1);
        int space = text.lastIndexOf(' ', end);
        if (space >= text.offsetByCodePoints(0, MAX_ITEM_LENGTH - 24)) {
            end = space;
        }
        return text.substring(0, end).trim() + "…";
    }

    private static final class Summary {
        final List<String> items = new ArrayList<>(MAX_ITEMS);
        boolean listed;

        void add(String text, boolean listItem) {
            if (listItem && !listed) {
                items.clear();
                listed = true;
            }
            if ((listItem || !listed) && items.size() < MAX_ITEMS) {
                String item = shorten(text);
                if (!items.contains(item)) {
                    items.add(item);
                }
            }
        }
    }
}
