package tw.nekomimi.nekogram.helpers;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.CharacterStyle;
import android.text.style.ReplacementSpan;
import android.text.style.URLSpan;

import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.URLSpanReplacement;
import org.telegram.ui.Components.URLSpanUserMention;

import static org.telegram.messenger.AndroidUtilities.dp;

/** Chat layout decoration. The message text, its clickable span and all Telegram entities stay intact. */
public final class ForwardSourcePill extends ReplacementSpan {
    private static final Object SOURCE_NAME = new Object();

    public static void mark(TLRPC.Message message, CharSequence text, boolean hide) {
        if (!(text instanceof Spannable)) return;
        Spannable buffer = (Spannable) text;
        buffer.removeSpan(SOURCE_NAME);
        if (hide || message.fwd_from != null || message.action != null || message.entities == null || message.entities.isEmpty()) return;
        TLRPC.MessageEntity source = ForwardCopyLayout.findSource(message.message, message.entities, LocaleController.getString(R.string.ForwardCopyFrom));
        if (source == null) return;
        int start = source.offset, end = start + source.length;
        if (end > text.length() || !TextUtils.regionMatches(message.message, 0, text, 0, end)
                || end < text.length() && text.charAt(end) != '\n') return;
        // Only decorate a link that survived the normal link and visibility filters.
        for (URLSpan span : buffer.getSpans(start, end, URLSpan.class)) {
            if (buffer.getSpanStart(span) != start || buffer.getSpanEnd(span) != end) continue;
            if (source instanceof TLRPC.TL_messageEntityTextUrl) {
                if (!(span instanceof URLSpanReplacement) || !source.url.equals(span.getURL())) continue;
            } else {
                long id = source instanceof TLRPC.TL_messageEntityMentionName ? ((TLRPC.TL_messageEntityMentionName) source).user_id
                    : ((TLRPC.TL_inputMessageEntityMentionName) source).user_id.user_id;
                if (!(span instanceof URLSpanUserMention) || !Long.toString(id).equals(span.getURL())) continue;
            }
            buffer.setSpan(SOURCE_NAME, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return;
        }
    }

    public static CharSequence forLayout(CharSequence text, TextPaint paint, int maxWidth) {
        if (!(text instanceof Spanned)) return text;
        Spanned original = (Spanned) text;
        int start = original.getSpanStart(SOURCE_NAME);
        if (start < 0 || maxWidth <= dp(32)) return text;
        int end = original.getSpanEnd(SOURCE_NAME);
        SpannableString layout = new SpannableString(text);
        // Emoji and bidi runs belong to the inner name layout. Keep the outer link on exactly
        // the same UTF-16 range so text, caption and accessibility hit testing share its target.
        for (CharacterStyle span : layout.getSpans(start, end, CharacterStyle.class)) {
            if (!(span instanceof URLSpan && layout.getSpanStart(span) == start && layout.getSpanEnd(span) == end)) layout.removeSpan(span);
        }
        layout.setSpan(new ForwardSourcePill(text.subSequence(start, end).toString(), paint, maxWidth), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return layout;
    }

    public static final class CaptionHeader {
        public final int bodyStart;
        public final StaticLayout layout;
        public final URLSpan link;
        public final RectF linkBounds = new RectF();

        private CaptionHeader(int bodyStart, StaticLayout layout) {
            this.bodyStart = bodyStart;
            this.layout = layout;
            URLSpan sourceLink = null;
            if (layout.getText() instanceof Spanned) {
                Spanned text = (Spanned) layout.getText();
                int start = text.getSpanStart(SOURCE_NAME), end = text.getSpanEnd(SOURCE_NAME);
                if (start >= 0 && end > start) {
                    for (URLSpan span : text.getSpans(start, end, URLSpan.class)) {
                        if (text.getSpanStart(span) != start || text.getSpanEnd(span) != end) continue;
                        Path path = new Path();
                        layout.getSelectionPath(start, end, path);
                        path.computeBounds(linkBounds, true);
                        sourceLink = span;
                        break;
                    }
                }
            }
            link = sourceLink;
        }
    }

    /** Split only the display, keeping the full caption and its original clickable spans on the wire. */
    public static CaptionHeader captionHeader(TLRPC.Message message, CharSequence caption, TextPaint paint, int width) {
        if (caption == null || width <= dp(48) || message.fwd_from != null || message.action != null || message.invert_media) return null;
        int start = ForwardCopyLayout.captionBodyStart(message.message, message.entities, LocaleController.getString(R.string.ForwardCopyFrom));
        if (start == 0 || start >= caption.length() || !TextUtils.regionMatches(message.message, 0, caption, 0, start)) return null;
        CharSequence text = forLayout(caption.subSequence(0, start - 1), paint, width);
        StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setIncludePad(false).build();
        return new CaptionHeader(start, layout);
    }

    static ForwardSourceLink target(CharSequence text, CharacterStyle pressed) {
        if (!(text instanceof Spanned) || !(pressed instanceof URLSpan)) return null;
        Spanned buffer = (Spanned) text;
        int start = buffer.getSpanStart(SOURCE_NAME);
        if (start < 0 || start != buffer.getSpanStart(pressed) || buffer.getSpanEnd(SOURCE_NAME) != buffer.getSpanEnd(pressed)) return null;
        String url = ((URLSpan) pressed).getURL();
        return pressed instanceof URLSpanUserMention ? ForwardSourceLink.profile(Utilities.parseLong(url), null) : ForwardSourceLink.parse(url);
    }

    private final TextPaint namePaint;
    private final StaticLayout nameLayout;
    private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable arrow;
    private final int padding = dp(6), verticalPadding = dp(2), gap = dp(3);
    private final int icon, width, height, baseline;
    private int arrowColor;

    private ForwardSourcePill(String name, TextPaint paint, int maxWidth) {
        namePaint = new TextPaint(paint);
        namePaint.setTextSize(paint.getTextSize() * .9f);
        namePaint.setTypeface(AndroidUtilities.bold());
        namePaint.setUnderlineText(false);
        CharSequence label = Emoji.replaceEmoji(name, namePaint.getFontMetricsInt(), false);
        icon = Math.min(dp(16), Math.round(namePaint.getTextSize()));
        int chrome = padding * 2 + gap + icon;
        int labelWidth = Math.max(1, Math.min(maxWidth - chrome, (int) Math.ceil(Layout.getDesiredWidth(label, namePaint))));
        nameLayout = new StaticLayout(label, namePaint, labelWidth, Layout.Alignment.ALIGN_NORMAL, 1, 0, false);
        width = chrome + labelWidth;
        height = nameLayout.getHeight() + 2 * verticalPadding;
        baseline = nameLayout.getLineBaseline(0) + verticalPadding;
        arrow = ContextCompat.getDrawable(ApplicationLoader.applicationContext, R.drawable.mini_forwarded).mutate();
    }

    @Override
    public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
        if (fm != null) {
            fm.ascent = fm.top = -baseline;
            fm.descent = fm.bottom = height - baseline;
        }
        return width;
    }

    @Override
    public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint paint) {
        int color = paint instanceof TextPaint ? ((TextPaint) paint).linkColor : paint.getColor();
        namePaint.setColor(color);
        background.setColor(Theme.multAlpha(color, .15f));
        float radius = Math.min(height / 2f, dp(14));
        canvas.save();
        canvas.translate(x, y - baseline);
        canvas.drawRoundRect(0, 0, width, height, radius, radius, background);
        boolean rtl = nameLayout.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT;
        int iconX = rtl ? width - padding - icon : padding;
        int iconY = (height - icon) / 2;
        if (arrowColor != color) arrow.setTint(arrowColor = color);
        arrow.setBounds(iconX, iconY, iconX + icon, iconY + icon);
        arrow.draw(canvas);
        canvas.translate(rtl ? padding : padding + icon + gap, verticalPadding);
        nameLayout.draw(canvas);
        canvas.restore();
    }
}
