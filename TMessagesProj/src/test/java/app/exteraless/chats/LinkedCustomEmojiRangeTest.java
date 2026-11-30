package app.exteraless.chats;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class LinkedCustomEmojiRangeTest {
    @Test public void expandingEmojiKeepsHeadingOutsideAndTheWholeBodyInsideTheQuote() {
        String header = "Источник";
        String body = "до 🌊 после";
        String old = header + "\n" + body;
        int start = old.indexOf("🌊"), end = start + "🌊".length();
        String replacement = "dive://emoji/123456";
        String sent = old.substring(0, start) + replacement + old.substring(end);
        TLRPC.MessageEntity title = new TLRPC.TL_messageEntityTextUrl();
        title.length = header.length();
        TLRPC.MessageEntity quote = new TLRPC.TL_messageEntityBlockquote();
        quote.offset = header.length() + 1;
        quote.length = body.length();
        TLRPC.MessageEntity emoji = new TLRPC.TL_messageEntityCustomEmoji();
        emoji.offset = start;
        emoji.length = end - start;
        TLRPC.MessageEntity bold = new TLRPC.TL_messageEntityBold();
        bold.offset = old.indexOf("после");
        bold.length = "после".length();
        LinkedCustomEmoji.shiftEntities(Arrays.asList(title, quote, emoji, bold), 2, start, end, replacement.length() - emoji.length);
        assertEquals(header, sent.substring(title.offset, title.offset + title.length));
        assertEquals("до " + replacement + " после", sent.substring(quote.offset, quote.offset + quote.length));
        assertEquals("после", sent.substring(bold.offset, bold.offset + bold.length));
    }
}
