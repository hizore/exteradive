package app.exteraless.chats;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class LinkedCustomEmojiRangeTest {
    @Test public void replyPreviewIncludesTheWholeFifthEmojiInsteadOfAnIdFragment() {
        long documentId = 5408858711234567890L;
        String emoji = LinkedCustomEmoji.PREFIX + documentId;
        String message = emoji.repeat(5);
        ArrayList<TLRPC.MessageEntity> entities = new ArrayList<>();
        assertTrue(LinkedCustomEmoji.parse(message, entities));
        assertEquals(emoji.repeat(4) + "dive://emoji/540885871", message.substring(0, 150));

        CharSequence preview = LinkedCustomEmoji.limitPreview(message, entities, 150);
        assertSame(message, preview);
        assertEquals(5, entities.size());
        TLRPC.TL_messageEntityCustomEmoji last = (TLRPC.TL_messageEntityCustomEmoji) entities.get(4);
        assertEquals(documentId, last.document_id);
        assertEquals(emoji, preview.subSequence(last.offset, last.offset + last.length).toString());
    }

    @Test public void captionPreviewStopsImmediatelyAfterTheEmojiAtTheLimit() {
        String prefix = "a".repeat(148) + "\n";
        String emoji = LinkedCustomEmoji.PREFIX + "5408858711234567890";
        String caption = prefix + emoji + " after the preview";
        ArrayList<TLRPC.MessageEntity> entities = new ArrayList<>();
        assertTrue(LinkedCustomEmoji.parse(caption, entities));

        assertEquals(prefix + emoji, LinkedCustomEmoji.limitPreview(caption, entities, 150));
        assertEquals(prefix, LinkedCustomEmoji.limitPreview(caption, entities, prefix.length()));
        assertEquals(prefix + "d", caption.substring(0, 150));
    }

    @Test public void previewKeepsOrdinaryTextLimitButNeverSplitsASurrogatePair() {
        String prefix = "a".repeat(149);
        assertEquals(prefix + "b", LinkedCustomEmoji.limitPreview(prefix + "bc", null, 150));
        assertEquals(prefix + "🌊", LinkedCustomEmoji.limitPreview(prefix + "🌊b", null, 150));
    }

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
