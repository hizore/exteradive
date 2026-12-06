package tw.nekomimi.nekogram.helpers;

import org.junit.Test;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.TLRPC.TL_textWithEntities;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tgnet.tl.TL_keyboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;
import static tw.nekomimi.nekogram.helpers.ForwardCopyLayout.Kind;
import static tw.nekomimi.nekogram.helpers.ForwardCopyLayout.Part;

public class ForwardRichSourceTest {
    private static final String FROM = "Переслано от";
    private static final String NAME = "🌊 Автор";
    private final TL_textWithEntities source = ForwardCopyLayout.channelHeader(FROM, NAME, null, 73, 8);

    @Test public void onlyPremiumOutsideSecretChatsUsesARichButton() {
        TL_textWithEntities body = body("Текст\nс новой строки 🌊");
        for (boolean premium : new boolean[]{false, true}) {
            for (boolean encrypted : new boolean[]{false, true}) {
                List<Part> parts = layout(Kind.TEXT, Collections.emptyList(), body, 64, premium, encrypted);
                assertEquals(1, parts.size());
                Part part = parts.get(0);
                assertEquals(1, part.messageCount());
                if (!premium || encrypted) {
                    assertNull(part.richSource);
                    assertEquals(FROM + " " + NAME + "\n" + body.text, part.content.text);
                    assertEquals(2, part.content.entities.size());
                    assertTrue(part.content.entities.get(1) instanceof TLRPC.TL_messageEntityBlockquote);
                    continue;
                }
                TL_iv.RichMessage received = roundTrip(part.richSource);
                assertEquals(FROM + " ", ((TL_iv.textPlain) received.blocks.get(0).text.texts.get(0)).text);
                assertEquals(NAME, ((TL_iv.textPlain) button(received).text).text);
                assertEquals(2, received.blocks.size());
                assertTrue(received.blocks.get(1) instanceof TL_iv.pageBlockParagraph);
                assertEquals(body.text, ((TL_iv.textPlain) received.blocks.get(1).text).text);
                assertNotNull(ForwardRichSource.tapTarget(received, button(received), "Forwarded from"));
            }
        }
    }

    @Test public void addressOfTheExactSourceSurvivesWireSerialization() {
        TL_iv.RichMessage received = roundTrip(ForwardRichSource.create(source, FROM, true, false, 1));
        TL_iv.textButton button = button(received);
        assertEquals("tg://privatepost?channel=73&post=8", ((TL_keyboard.TL_inlineButtonTypeUrl) button.type).url);
        ForwardSourceLink link = ForwardRichSource.tapTarget(received, button, "Forwarded from");
        assertNotNull(link);
        assertEquals(73, link.chatId);
        assertEquals(8, link.messageId);
        assertNull(ForwardRichSource.tapTarget(received, new TL_iv.textButton(), FROM));
        ((TL_iv.textPlain) received.blocks.get(0).text.texts.get(0)).text = "Read more ";
        assertNull(ForwardRichSource.tapTarget(received, button, FROM));
    }

    @Test public void sentPublicButtonUsesNativeDomainAndPostParameters() {
        TL_textWithEntities publicPost = ForwardCopyLayout.channelHeader(FROM, NAME, "dive", 73, 8);
        TL_iv.RichMessage received = roundTrip(ForwardRichSource.create(publicPost, FROM, true, false, 1));
        TL_iv.textButton button = button(received);
        assertEquals("tg://resolve?domain=dive&post=8&ed1=73", ((TL_keyboard.TL_inlineButtonTypeUrl) button.type).url);
        ForwardSourceLink link = ForwardRichSource.tapTarget(received, button, FROM);
        assertNotNull(link);
        assertEquals("dive", link.chatUsername);
        assertEquals(73, link.chatId);
        assertEquals(8, link.messageId);
    }

    @Test public void existingRichCopiesWithAQuoteAndLegacyLinksStillOpen() {
        ForwardRichSource original = ForwardRichSource.create(source, FROM, true, false, 1);
        ((TL_keyboard.TL_inlineButtonTypeUrl) button(original.message).type).url = "https://t.me/dive/8#ed1:73";
        TL_iv.pageBlockBlockquote quote = new TL_iv.pageBlockBlockquote();
        quote.text = new TL_iv.textPlain();
        ((TL_iv.textPlain) quote.text).text = "Старая цитата";
        quote.caption = new TL_iv.textEmpty();
        original.message.blocks.add(quote);
        TL_iv.RichMessage received = roundTrip(original);
        ForwardSourceLink link = ForwardRichSource.tapTarget(received, button(received), FROM);
        assertNotNull(link);
        assertEquals(73, link.chatId);
        assertEquals(8, link.messageId);
    }

    @Test public void hiddenAuthorHasADisabledButtonAndKnownPrivateAuthorUsesAProfileButton() {
        TL_textWithEntities hidden = ForwardCopyLayout.header(FROM, NAME, null);
        ForwardRichSource rich = ForwardRichSource.create(hidden, FROM, true, false, 1);
        TL_iv.RichMessage received = roundTrip(rich);
        assertEquals(NAME, ((TL_iv.textPlain) button(received).text).text);
        assertTrue(button(received).type instanceof TL_keyboard.TL_inlineButtonTypeDisabled);
        assertTrue(rich.users.isEmpty());
        assertNull(ForwardRichSource.tapTarget(received, button(received), FROM));

        TLRPC.TL_inputUser author = new TLRPC.TL_inputUser();
        author.user_id = 7123456789L;
        author.access_hash = 27L;
        TL_textWithEntities named = ForwardCopyLayout.userHeader(FROM, NAME, null, author.user_id, author);
        rich = ForwardRichSource.create(named, FROM, true, false, 1);
        assertEquals(Collections.singletonList(author), rich.users);
        assertEquals(author.user_id, ((TL_keyboard.TL_inlineButtonTypeUserProfile) button(roundTrip(rich)).type).user_id);
    }

    @Test public void formattedTextSharesTheMessageWithTheSourceButton() {
        TL_textWithEntities body = body("Курсив 🌊");
        TLRPC.TL_messageEntityItalic italic = new TLRPC.TL_messageEntityItalic();
        italic.length = 6;
        body.entities.add(italic);
        List<Part> parts = layout(Kind.TEXT, Collections.emptyList(), body, 64, true, false);
        assertEquals(1, parts.size());
        TL_iv.RichMessage received = roundTrip(parts.get(0).richSource);
        assertEquals(2, received.blocks.size());
        assertTrue(received.blocks.get(1) instanceof TL_iv.pageBlockParagraph);
        List<TL_iv.RichText> runs = received.blocks.get(1).text.texts;
        assertTrue(runs.get(0) instanceof TL_iv.textItalic);
        assertEquals("Курсив", ((TL_iv.textPlain) runs.get(0).text).text);
        assertEquals(" 🌊", ((TL_iv.textPlain) runs.get(1)).text);
        assertNotNull(ForwardRichSource.tapTarget(received, button(received), FROM));
    }

    @Test public void richTextUsesTheRichLimitNotTheStandardMessageLimit() {
        TL_textWithEntities body = body("🌊" + "1".repeat(100));
        List<Part> parts = new ArrayList<>();
        ForwardCopyLayout.layoutPost(parts, Kind.TEXT, Collections.emptyList(), source, body, 64, 32, true,
                ForwardRichSource.create(source, FROM, true, false, 1), 256, false);
        assertEquals(1, parts.size());
        TL_iv.RichMessage received = roundTrip(parts.get(0).richSource);
        assertEquals(body.text, ((TL_iv.textPlain) received.blocks.get(1).text).text);
    }

    @Test public void aQuoteAuthoredInTheOriginalPostIsNotAnAddedWrapper() {
        String text = "Вступление\nЦитата\nКонец";
        TLRPC.TL_messageEntityBlockquote quote = new TLRPC.TL_messageEntityBlockquote();
        quote.offset = text.indexOf("Цитата");
        quote.length = "Цитата".length();
        TL_textWithEntities body = new TL_textWithEntities();
        ForwardCopyLayout.appendBody(body, text, Collections.singletonList(quote), null, false);

        List<Part> rich = layout(Kind.TEXT, Collections.emptyList(), body, 64, true, false);
        assertEquals(1, rich.size());
        assertNull(rich.get(0).richSource);
        TL_textWithEntities combined = rich.get(0).content;
        assertEquals(source.text + "\n" + text, combined.text);
        assertEquals(3, combined.entities.size());
        assertSame(combined.entities.get(1), ForwardCopyLayout.findSource(combined.text, combined.entities, FROM));
        TLRPC.MessageEntity original = combined.entities.get(2);
        assertTrue(original instanceof TLRPC.TL_messageEntityBlockquote);
        assertEquals(source.text.length() + 1 + quote.offset, original.offset);
        assertEquals(quote.length, original.length);

        List<Part> regular = layout(Kind.TEXT, Collections.emptyList(), body, 64, false, false);
        assertEquals(1, regular.size());
        assertEquals(2, regular.get(0).content.entities.size());
        assertEquals(text.length(), regular.get(0).content.entities.get(1).length);
    }

    @Test public void mediaAlbumKeepsItsGroupAndCarriesTheSourceWithoutAnotherMessage() {
        List<MessageObject> media = Collections.nCopies(3, null);
        for (String caption : new String[]{"", "Подпись 🌊"}) {
            List<Part> parts = layout(Kind.VISUAL, media, body(caption), 64, true, false);
            assertEquals(1, parts.size());
            Part album = parts.get(0);
            assertEquals(Kind.VISUAL, album.kind);
            assertSame(media, album.items);
            assertEquals(caption.isEmpty(), album.captionAbove);
            assertNull(album.richSource);
            assertEquals(source.text + (caption.isEmpty() ? "" : "\n" + caption), album.content.text);
            assertNotNull(ForwardCopyLayout.findSource(album.content.text, album.content.entities, FROM));
            assertEquals(3, album.messageCount());
        }
        List<Part> regular = layout(Kind.VISUAL, media, body(""), 64, false, false);
        assertEquals(1, regular.size());
        assertTrue(regular.get(0).captionAbove);
        assertEquals(3, regular.get(0).messageCount());
    }

    @Test public void videoAndCaptionStayWithTheSourceButtonInOneRichMessage() {
        TL_textWithEntities source = ForwardCopyLayout.channelHeader("Forwarded from", "kraydan", "kraydan", 73, 8);
        TL_textWithEntities caption = body("Дмитрий Анатольевич Медведев — российский государственный и политический деятель.");
        List<Part> parts = new ArrayList<>();
        ForwardCopyLayout.layoutPost(parts, Kind.VISUAL, Collections.singletonList(null), source, caption, 4096, 1024, true,
                ForwardRichSource.create(source, "Forwarded from", true, false, 1), 32768, true);
        assertEquals(1, parts.size());
        Part part = parts.get(0);
        assertEquals(1, part.messageCount());
        assertEquals(source.text + "\n" + caption.text, part.content.text); // Still one media message if upload fails.
        assertEquals(source.text.length() + 1, ForwardCopyLayout.captionBodyStart(part.content.text, part.content.entities, FROM));
        assertNotNull(part.richSource);

        TLRPC.TL_document video = new TLRPC.TL_document();
        video.id = 101;
        video.access_hash = 1234;
        video.mime_type = "video/mp4";
        TLRPC.TL_documentAttributeVideo attr = new TLRPC.TL_documentAttributeVideo();
        attr.w = 310;
        attr.h = 228;
        attr.duration = 13;
        video.attributes.add(attr);
        assertFalse(part.richSource.addVideo(video, true));
        assertEquals(1, part.richSource.message.blocks.size());
        video.file_reference = new byte[]{1};
        assertTrue(part.richSource.addVideo(video, true));

        TL_iv.RichMessage received = roundTrip(part.richSource);
        assertEquals(2, received.blocks.size());
        assertEquals("kraydan", ((TL_iv.textPlain) button(received).text).text);
        assertEquals(8, ForwardRichSource.tapTarget(received, button(received), FROM).messageId);
        TL_iv.pageBlockVideo block = (TL_iv.pageBlockVideo) received.blocks.get(1);
        assertEquals(video.id, block.video_id);
        assertTrue(block.spoiler);
        assertEquals(video.id, received.documents.get(0).id);
        assertEquals(caption.text, ((TL_iv.textPlain) block.caption.text).text);
    }

    @Test public void richPhotoCanKeepTheWholeCaptionEvenIfTheNativeCaptionLimitIsSmaller() {
        TL_textWithEntities caption = body("Подпись 🌊");
        List<Part> parts = new ArrayList<>();
        ForwardCopyLayout.layoutPost(parts, Kind.VISUAL, Collections.singletonList(null), source, caption, 4096, 12, true,
                ForwardRichSource.create(source, FROM, true, false, 1), 32768, true);
        assertEquals(1, parts.size());
        Part part = parts.get(0);
        assertEquals(1, part.messageCount());
        assertNull(part.content);
        TLRPC.TL_photo photo = new TLRPC.TL_photo();
        photo.id = 102;
        photo.access_hash = 5678;
        photo.file_reference = new byte[]{2};
        assertTrue(part.richSource.addPhoto(photo, false));
        TL_iv.RichMessage received = roundTrip(part.richSource);
        TL_iv.pageBlockPhoto block = (TL_iv.pageBlockPhoto) received.blocks.get(1);
        assertEquals(photo.id, block.photo_id);
        assertEquals(caption.text, ((TL_iv.textPlain) block.caption.text).text);
        assertEquals(photo.id, received.photos.get(0).id);
    }

    @Test public void webPreviewStaysAttachedToItsOriginalText() {
        String url = "https://example.com";
        TL_textWithEntities body = body(url);
        TLRPC.TL_messageEntityUrl entity = new TLRPC.TL_messageEntityUrl();
        entity.length = url.length();
        body.entities.add(entity);
        List<MessageObject> messages = Collections.singletonList(null);
        List<Part> parts = layout(Kind.WEB_PREVIEW, messages, body, 64, true, false);
        assertEquals(1, parts.size());
        Part preview = parts.get(0);
        assertEquals(Kind.WEB_PREVIEW, preview.kind);
        assertSame(messages, preview.items);
        assertTrue(preview.captionAbove);
        assertNull(preview.richSource);
        assertEquals(source.text + "\n" + url, preview.content.text);
        assertEquals(3, preview.content.entities.size());
        TLRPC.MessageEntity original = preview.content.entities.get(2);
        assertTrue(original instanceof TLRPC.TL_messageEntityUrl);
        assertEquals(url.length(), original.length);
        assertEquals(source.text.length() + 1, original.offset);
    }

    @Test public void formattedAlbumCaptionIsNotWrappedInAQuote() {
        TL_textWithEntities body = body("🌊 Подпись");
        TLRPC.TL_messageEntityBold bold = new TLRPC.TL_messageEntityBold();
        bold.offset = "🌊 ".length();
        bold.length = "Подпись".length();
        body.entities.add(bold);

        List<Part> parts = layout(Kind.VISUAL, Collections.nCopies(2, null), body, 64, true, false);
        assertEquals(1, parts.size());
        TL_textWithEntities caption = parts.get(0).content;
        assertEquals(source.text + "\n" + body.text, caption.text);
        assertEquals(3, caption.entities.size());
        assertTrue(caption.entities.get(2) instanceof TLRPC.TL_messageEntityBold);
        assertEquals(source.text.length() + 1 + bold.offset, caption.entities.get(2).offset);
        assertEquals(bold.length, caption.entities.get(2).length);
    }

    private List<Part> layout(Kind kind, List<MessageObject> items, TL_textWithEntities body, int limit,
                              boolean premium, boolean encrypted) {
        List<Part> parts = new ArrayList<>();
        ForwardCopyLayout.layoutPost(parts, kind, items, source, body, limit, 64, !encrypted,
                ForwardRichSource.create(source, FROM, premium, encrypted, 1));
        return parts;
    }

    private static TL_textWithEntities body(String text) {
        TL_textWithEntities body = new TL_textWithEntities();
        body.text = text;
        return body;
    }

    private static TL_iv.textButton button(TL_iv.RichMessage message) {
        return (TL_iv.textButton) message.blocks.get(0).text.texts.get(1);
    }

    private static TL_iv.RichMessage roundTrip(ForwardRichSource rich) {
        SerializedData output = new SerializedData();
        rich.message.serializeToStream(output);
        SerializedData input = new SerializedData(output.toByteArray());
        return TL_iv.RichMessage.TLdeserialize(input, input.readInt32(true), true);
    }
}
