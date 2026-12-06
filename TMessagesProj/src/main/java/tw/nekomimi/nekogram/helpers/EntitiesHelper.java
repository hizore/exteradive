package tw.nekomimi.nekogram.helpers;

import android.text.SpannableStringBuilder;
import android.text.Spanned;

import org.telegram.utils.code.highlight.CodeHighlighting;
import org.telegram.messenger.LinkifyPort;
import org.telegram.messenger.MediaDataController;
import org.telegram.ui.Components.TextStyleSpan;
import org.telegram.ui.Components.URLSpanReplacement;

import java.util.ArrayList;
import java.util.regex.Pattern;

public class EntitiesHelper {

    private static final Pattern[] PATTERNS = new Pattern[]{
            Pattern.compile("^`{3}(.*?)[\\n\\r](.*?[\\n\\r]?)`{3}", Pattern.MULTILINE | Pattern.DOTALL), // pre
            Pattern.compile("^`{3}[\\n\\r]?(.*?)[\\n\\r]?`{3}", Pattern.MULTILINE | Pattern.DOTALL), // pre
            Pattern.compile("`{3}([^`]+)`{3}"), // pre
            Pattern.compile("`([^`]+?)`", Pattern.DOTALL), // code
            Pattern.compile("[*]{2}([^*\\n]+)[*]{2}"), // bold
            Pattern.compile("_{2}([^_\\n]+)_{2}"), // italic
            Pattern.compile("~{2}([^~\\n]+)~{2}"), // strike
            Pattern.compile("[|]{2}([^|\\n]+)[|]{2}"), // spoiler
            Pattern.compile("\\[([^]]+?)]\\(" + LinkifyPort.WEB_URL_REGEX + "\\)")}; // link

    private record Match(int start, int end, int contentStart, int contentEnd, String argument) {}

    public static void parseMarkdown(CharSequence[] message, boolean allowStrike) {
        var spannable = new SpannableStringBuilder(message[0]);
        for (int i = 0; i < PATTERNS.length; i++) {
            if (!allowStrike && i == 6) {
                continue;
            }
            var m = PATTERNS[i].matcher(spannable);
            var matches = new ArrayList<Match>();
            find:
            while (m.find()) {
                var start = m.start();
                var end = m.end();
                var length = i < 3 ? 3 : i > 3 && i != 8 ? 2 : 1;
                var textStyleSpans = spannable.getSpans(start, end, TextStyleSpan.class);
                for (var textStyleSpan : textStyleSpans) {
                    if (!textStyleSpan.isMono()) {
                        continue;
                    }
                    int spanStart = spannable.getSpanStart(textStyleSpan);
                    int spanEnd = spannable.getSpanEnd(textStyleSpan);
                    if (spanStart < start + length || spanEnd > end - length) {
                        continue find;
                    }
                }
                var codeHighlightingSpans = spannable.getSpans(start, end, CodeHighlighting.Span.class);
                for (var codeHighlightingSpan : codeHighlightingSpans) {
                    int spanStart = spannable.getSpanStart(codeHighlightingSpan);
                    int spanEnd = spannable.getSpanEnd(codeHighlightingSpan);
                    if (spanStart < start + length || spanEnd > end - length) {
                        continue find;
                    }
                }

                int group = i == 0 ? 2 : 1;
                int contentStart = m.start(group);
                int contentEnd = m.end(group);
                if (i == 0 && contentEnd > contentStart && spannable.charAt(contentEnd - 1) == '\n') {
                    contentEnd--;
                }
                matches.add(new Match(start, end, contentStart, contentEnd, i == 0 ? m.group(1) : i == 8 ? m.group(2) : null));
            }
            // Use the match offsets: an identical occurrence may have been skipped inside code.
            for (int j = matches.size() - 1; j >= 0; j--) {
                Match match = matches.get(j);
                spannable.delete(match.contentEnd, match.end);
                spannable.delete(match.start, match.contentStart);
                int end = match.start + match.contentEnd - match.contentStart;
                if (end == match.start) {
                    continue;
                }
                if (i == 0) {
                    String code = spannable.subSequence(match.start, end).toString();
                    spannable.setSpan(new CodeHighlighting.Span(true, 0, null, match.argument, code), match.start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if (i < 8) {
                    var run = new TextStyleSpan.TextStyleRun();
                    run.flags = switch (i) {
                        case 1, 2, 3 -> TextStyleSpan.FLAG_STYLE_MONO;
                        case 4 -> TextStyleSpan.FLAG_STYLE_BOLD;
                        case 5 -> TextStyleSpan.FLAG_STYLE_ITALIC;
                        case 6 -> TextStyleSpan.FLAG_STYLE_STRIKE;
                        default -> TextStyleSpan.FLAG_STYLE_SPOILER;
                    };
                    MediaDataController.addStyleToText(new TextStyleSpan(run), match.start, end, spannable, true);
                } else {
                    spannable.setSpan(new URLSpanReplacement(app.exteraless.utils.AppUtils.ensureUrlHasHttps(match.argument)), match.start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        }
        message[0] = spannable;
    }
}
