import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MarkdownFormattingTest {
    static final MediaDataController controller = new MediaDataController();

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static TLRPC.MessageEntity entity(List<TLRPC.MessageEntity> entities, Class<?> type, int offset, int length) {
        return entities.stream().filter(e -> type.isInstance(e) && e.offset == offset && e.length == length)
                .findFirst().orElseThrow(() -> new AssertionError(type.getSimpleName() + " missing at " + offset + ":" + length));
    }

    static void style(SpannableStringBuilder text, int flags, int start, int end) {
        var run = new TextStyleSpan.TextStyleRun();
        run.flags = flags;
        text.setSpan(new TextStyleSpan(run), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static void verifySendModes(int parser) {
        NaConfig.parser = parser;
        String draft = "\uD83D\uDCAC Bold **typed** link";
        for (boolean disabled : new boolean[]{false, true}) {
            NaConfig.disabled = disabled;
            for (Boolean override : new Boolean[]{null, true, false}) {
                var styled = new SpannableStringBuilder(draft);
                style(styled, TextStyleSpan.FLAG_STYLE_BOLD, 3, 7);
                styled.setSpan(new URLSpanReplacement("https://example.com"), 18, 22, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                CharSequence[] message = {styled};
                boolean parsed = override == null ? !disabled : override;
                var entities = controller.getEntitiesWithMarkdownOverride(message, true, override);
                check(message[0].toString().equals(parsed ? "\uD83D\uDCAC Bold typed link" : draft), "wrong Markdown mode");
                check(entities.size() == (parsed ? 3 : 2), "wrong number of entities");
                entity(entities, TLRPC.TL_messageEntityBold.class, 3, 4);
                var url = entity(entities, TLRPC.TL_messageEntityTextUrl.class, parsed ? 14 : 18, 4);
                check("https://example.com".equals(url.url), "manual link changed");
                if (parsed) entity(entities, TLRPC.TL_messageEntityBold.class, 8, 5);
                check(controller.containsMarkdown(styled, true), "typed syntax must be available even with parsing disabled");
                check(styled.toString().equals(draft), "probing Markdown changed the draft");

                message[0] = styled;
                controller.getEntities(message, true);
                check(message[0].toString().equals(disabled ? draft : "\uD83D\uDCAC Bold typed link"), "legacy extraction ignores the global mode");
                message[0] = styled;
                controller.getEntities(message, true, false);
                check(message[0].toString().equals(draft), "legacy extraction parsed an explicit opt-out");
            }
            var manualOnly = new SpannableStringBuilder("  bold link  ");
            style(manualOnly, TextStyleSpan.FLAG_STYLE_BOLD, 2, 6);
            manualOnly.setSpan(new URLSpanReplacement("https://example.com"), 7, 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            check(!controller.containsMarkdown(manualOnly, true), "a manual style or link isn't typed Markdown");
            check(!controller.containsMarkdown("~~strike~~", false), "strike is unsupported for this chat");
            check(controller.containsMarkdown("~~strike~~", true), "supported strike syntax was not detected");
            check(controller.containsMarkdown("`code`", true), "code syntax was not detected");
        }
    }

    static void verifyRepeatedSyntax() {
        NaConfig.parser = NekoConfig.MARKDOWN_PARSER_NEKO;
        String draft = "**same** **same** and **same**";
        var styled = new SpannableStringBuilder(draft);
        var code = new CodeHighlighting.Span(true, 0, null, "java", "**same**");
        styled.setSpan(code, 0, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        style(styled, TextStyleSpan.FLAG_STYLE_ITALIC, 11, 15);
        check(!controller.containsMarkdown(styled.subSequence(0, 8), true), "code protects literal markers");
        CharSequence[] message = {styled};
        var entities = controller.getEntitiesWithMarkdownOverride(message, true, true);
        check(message[0].toString().equals("**same** same and same"), "the parser rewrote the protected occurrence");
        check(styled.toString().equals(draft), "parsing mutated the input");
        entity(entities, TLRPC.TL_messageEntityPre.class, 0, 8);
        entity(entities, TLRPC.TL_messageEntityBold.class, 9, 4);
        entity(entities, TLRPC.TL_messageEntityItalic.class, 9, 4);
        entity(entities, TLRPC.TL_messageEntityBold.class, 18, 4);
    }

    static void verifyTypedLink() {
        NaConfig.parser = NekoConfig.MARKDOWN_PARSER_NEKO;
        NaConfig.disabled = true;
        String draft = "[site](https://example.com)";
        check(controller.containsMarkdown(draft, true), "a typed link should offer a Markdown choice");
        CharSequence[] message = {draft};
        var literal = controller.getEntitiesWithMarkdownOverride(message, true, false);
        check(literal.stream().noneMatch(e -> e instanceof TLRPC.TL_messageEntityTextUrl), "a typed link was parsed on opt-out");
        check(message[0].toString().equals(draft), "opt-out changed the link syntax");
        var entities = controller.getEntitiesWithMarkdownOverride(message, true, true);
        check(message[0].toString().equals("site"), "explicit parse did not strip the link syntax");
        var url = entity(entities, TLRPC.TL_messageEntityTextUrl.class, 0, 4);
        check("https://example.com".equals(url.url), "the typed link lost its URL");
    }

    public static void main(String[] args) {
        verifySendModes(NekoConfig.MARKDOWN_PARSER_NEKO);
        verifySendModes(NekoConfig.MARKDOWN_PARSER_TELEGRAM);
        verifyRepeatedSyntax();
        verifyTypedLink();
    }

    // Small host substitutes. The two parsers, span collection and entity ranges come from production.
    static class MediaDataController {
        // INSERT_ENTITY_METHODS
        static void addTonAddressEntities(CharSequence text, ArrayList<TLRPC.MessageEntity> entities) {}
        MessagesController getMessagesController() { return new MessagesController(); }
    }

    // INSERT_ENTITIES_HELPER

    static class AndroidUtilities {
        // INSERT_TRIM
        static void addLinksSafe(Spannable text, int kind, boolean a, boolean b) {}
        static boolean intersect1d(int a, int b, int c, int d) { return a < d && b > c; }
        static CharSequence concat(CharSequence... parts) {
            var joined = new SpannableStringBuilder("");
            for (var part : parts) joined.append(part, 0, part.length());
            return joined;
        }
    }

    interface Spanned extends CharSequence {
        int SPAN_EXCLUSIVE_EXCLUSIVE = 33;
        <T> T[] getSpans(int start, int end, Class<T> type);
        int getSpanStart(Object span);
        int getSpanEnd(Object span);
    }
    interface Spannable extends Spanned {
        void setSpan(Object span, int start, int end, int flags);
        void removeSpan(Object span);
    }
    static class SpannableStringBuilder implements Spannable {
        private final StringBuilder text = new StringBuilder();
        private final List<Range> ranges = new ArrayList<>();
        private record Range(Object span, int start, int end) {}
        SpannableStringBuilder(CharSequence source) { append(source, 0, source.length()); }
        void append(CharSequence source, int start, int end) {
            int offset = text.length() - start;
            text.append(source, start, end);
            if (source instanceof Spanned spanned) {
                for (Object span : spanned.getSpans(start, end, Object.class)) {
                    setSpan(span, offset + Math.max(start, spanned.getSpanStart(span)),
                            offset + Math.min(end, spanned.getSpanEnd(span)), SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        void delete(int start, int end) {
            text.delete(start, end);
            ranges.replaceAll(r -> new Range(r.span, afterDelete(r.start, start, end), afterDelete(r.end, start, end)));
            ranges.removeIf(r -> r.start == r.end);
        }
        private static int afterDelete(int p, int start, int end) { return p >= end ? p - end + start : Math.min(start, p); }
        public void setSpan(Object span, int start, int end, int flags) {
            check(0 <= start && start <= end && end <= length(), "span range is outside text");
            if (start < end) { removeSpan(span); ranges.add(new Range(span, start, end)); }
        }
        public void removeSpan(Object span) { ranges.removeIf(r -> r.span == span); }
        public int getSpanStart(Object span) { return ranges.stream().filter(r -> r.span == span).mapToInt(Range::start).findFirst().orElse(-1); }
        public int getSpanEnd(Object span) { return ranges.stream().filter(r -> r.span == span).mapToInt(Range::end).findFirst().orElse(-1); }
        @SuppressWarnings("unchecked")
        public <T> T[] getSpans(int start, int end, Class<T> type) {
            return ranges.stream().filter(r -> r.start < end && r.end > start && type.isInstance(r.span))
                    .map(r -> type.cast(r.span)).toArray(n -> (T[]) Array.newInstance(type, n));
        }
        public CharSequence subSequence(int start, int end) {
            var subsequence = new SpannableStringBuilder("");
            subsequence.append(this, start, end);
            return subsequence;
        }
        public int length() { return text.length(); }
        public char charAt(int index) { return text.charAt(index); }
        public String toString() { return text.toString(); }
    }
    static class SpannedString extends SpannableStringBuilder { SpannedString(CharSequence source) { super(source); } }
    static class TextUtils {
        static int indexOf(CharSequence text, CharSequence needle, int start) { return text.toString().indexOf(needle.toString(), start); }
        static int indexOf(CharSequence text, char needle, int start) { return text.toString().indexOf(needle, start); }
        static String substring(CharSequence text, int start, int end) { return text.toString().substring(start, end); }
        static boolean isEmpty(CharSequence text) { return text == null || text.length() == 0; }
        static boolean equals(CharSequence a, CharSequence b) { return a.toString().contentEquals(b); }
    }
    static class CharacterStyle {}
    static class TextStyleSpan extends CharacterStyle {
        static final int FLAG_STYLE_BOLD = 1, FLAG_STYLE_ITALIC = 2, FLAG_STYLE_MONO = 4,
                FLAG_STYLE_STRIKE = 8, FLAG_STYLE_UNDERLINE = 16, FLAG_STYLE_SPOILER = 256;
        static class TextStyleRun {
            int flags;
            TextStyleRun() {}
            TextStyleRun(TextStyleRun src) { flags = src.flags; }
            void merge(TextStyleRun run) { flags |= run.flags; }
            void replace(TextStyleRun run) { flags = run.flags; }
        }
        final TextStyleRun run;
        TextStyleSpan(TextStyleRun run) { this.run = run; }
        int getStyleFlags() { return run.flags; }
        TextStyleRun getTextStyleRun() { return run; }
        boolean isMono() { return (run.flags & FLAG_STYLE_MONO) != 0; }
    }
    static class URLSpan extends CharacterStyle {
        final String url;
        URLSpan(String url) { this.url = url; }
        String getURL() { return url; }
    }
    static class URLSpanReplacement extends URLSpan {
        final TextStyleSpan.TextStyleRun run;
        URLSpanReplacement(String url) { this(url, null); }
        URLSpanReplacement(String url, TextStyleSpan.TextStyleRun run) { super(url); this.run = run; }
        TextStyleSpan.TextStyleRun getTextStyleRun() { return run; }
    }
    static class CodeHighlighting {
        static class Span extends CharacterStyle {
            final String lng;
            Span(boolean inline, int type, Object theme, String language, String code) { lng = language; }
        }
    }
    static class URLSpanUserMention extends URLSpan { URLSpanUserMention(String url) { super(url); } }
    static class QuoteSpan { boolean isCollapsing; }
    static class AnimatedEmojiSpan { Object document; long getDocumentId() { return 0; } }
    static class FormattedDateSpan extends URLSpan {
        final TLRPC.TL_messageEntityFormattedDate entity = new TLRPC.TL_messageEntityFormattedDate();
        FormattedDateSpan() { super(""); }
    }
    static class TLRPC {
        static class MessageEntity { int offset, length; String language, url; }
        static class TL_messageEntityBold extends MessageEntity {}
        static class TL_messageEntityItalic extends MessageEntity {}
        static class TL_messageEntitySpoiler extends MessageEntity {}
        static class TL_messageEntityStrike extends MessageEntity {}
        static class TL_messageEntityUnderline extends MessageEntity {}
        static class TL_messageEntityCode extends MessageEntity {}
        static class TL_messageEntityPre extends MessageEntity {}
        static class TL_messageEntityUrl extends MessageEntity {}
        static class TL_messageEntityTextUrl extends MessageEntity {}
        static class TL_messageEntityTonAddress extends MessageEntity {}
        static class TL_inputMessageEntityMentionName extends MessageEntity { Long user_id; }
        static class TL_messageEntityCustomEmoji extends MessageEntity { Object document; long document_id; }
        static class TL_messageEntityBlockquote extends MessageEntity { boolean collapsed; }
        static class TL_messageEntityFormattedDate extends MessageEntity {
            boolean relative, short_time, long_time, short_date, long_date, day_of_week;
            int date;
        }
    }
    static class NaConfig {
        static final NaConfig INSTANCE = new NaConfig();
        static boolean disabled;
        static int parser;
        NaConfig getDisableMarkdown() { return this; }
        NaConfig getMarkdownParser() { return this; }
        boolean Bool() { return disabled; }
        int Int() { return parser; }
    }
    static class NekoConfig { static final int MARKDOWN_PARSER_TELEGRAM = 0, MARKDOWN_PARSER_NEKO = 1; }
    interface GenericProvider<A, B> { B provide(A value); }
    @interface Nullable {}
    static class FileLog { static void e(Exception e) { throw new AssertionError(e); } }
    static class MessagesController { Long getInputUser(long id) { return id; } }
    static class Utilities {
        static int clamp(int val, int max, int min) { return Math.max(min, Math.min(max, val)); }
        static long parseLong(String s) { return Long.parseLong(s); }
    }
    static class Linkify { static final int WEB_URLS = 1; }
    static class LinkifyPort { static final String WEB_URL_REGEX = "(https?://[^\\s)]+)"; }
    static class app { static class exteraless { static class utils { static class AppUtils {
        static String ensureUrlHasHttps(String s) { return s; }
    } } } }
}
