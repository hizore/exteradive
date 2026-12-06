package tw.nekomimi.nekogram.helpers;

import org.junit.Test;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tgnet.TLRPC.TL_textWithEntities;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;
import static tw.nekomimi.nekogram.helpers.ForwardCopyLayout.Kind;
import static tw.nekomimi.nekogram.helpers.ForwardCopyLayout.Part;

public class ForwardCopyLayoutTest {
    private static final String FROM = "Переслано от";
    private final TL_textWithEntities channel = ForwardCopyLayout.channelHeader(FROM, "Канал 🌊", "dive", 73, 8);

    @Test public void publicProfileLinksOnlyTheDisplayNameEvenIfItContainsTheLabelOrEmoji() {
        String name = "🌊 Анна Переслано от";
        TL_textWithEntities source = ForwardCopyLayout.userHeader(FROM, name, "anna_dive", 42, null);
        TL_textWithEntities body = new TL_textWithEntities();
        body.text = "Сообщение";
        List<Part> parts = new ArrayList<>();
        ForwardCopyLayout.layoutPost(parts, Kind.TEXT, Collections.emptyList(), source, body, 4096, 1024, true);
        assertEquals(1, parts.size());
        TL_textWithEntities received = onWire(parts.get(0).content);
        assertEquals("Переслано от 🌊 Анна Переслано от\nСообщение", received.text);
        assertEquals(2, received.entities.size());
        assertTrue(received.entities.get(0) instanceof TLRPC.TL_messageEntityTextUrl);
        assertEquals("https://t.me/anna_dive?profile", received.entities.get(0).url);
        assertEquals(name, range(received, 0));
        assertTrue(received.entities.get(1) instanceof TLRPC.TL_messageEntityBlockquote);
        assertEquals(body.text, range(received, 1));
        assertSame(received.entities.get(0), ForwardCopyLayout.findSource(received.text, received.entities, "Forwarded from"));
    }

    @Test public void textSurvivesWireRoundTripWithSeparateHeaderAndQuoteRanges() {
        String text = "🎉 Первая\nстрока и ссылка";
        TLRPC.TL_messageEntityTextUrl link = new TLRPC.TL_messageEntityTextUrl();
        link.url = "https://example.com/article";
        link.offset = text.indexOf("ссылка");
        link.length = "ссылка".length();
        TLRPC.TL_messageEntityBlockquote oldQuote = new TLRPC.TL_messageEntityBlockquote();
        oldQuote.length = text.length();
        TL_textWithEntities body = new TL_textWithEntities();
        ForwardCopyLayout.appendBody(body, text, Arrays.asList(oldQuote, link), null, false);
        List<Part> parts = layout(Kind.TEXT, 0, body, 4096, 1024, true);
        assertEquals(1, parts.size());
        TL_textWithEntities received = onWire(parts.get(0).content);
        assertEquals("Переслано от Канал 🌊\n" + text, received.text);
        assertEquals(3, received.entities.size());
        assertEquals("Канал 🌊", range(received, 0));
        assertEquals("tg://resolve?domain=dive&post=8&ed1=73", received.entities.get(0).url);
        assertTrue(received.entities.get(1) instanceof TLRPC.TL_messageEntityBlockquote);
        assertEquals(text, range(received, 1));
        assertEquals("ссылка", range(received, 2));
        assertEquals(link.url, received.entities.get(2).url);
        assertEquals(text.indexOf("ссылка"), link.offset);
        TLRPC.MessageEntity source = received.entities.get(0);
        Collections.reverse(received.entities);
        assertSame(source, ForwardCopyLayout.findSource(received.text, received.entities, FROM));
    }

    @Test public void albumKeepsOneSourceAndCaptionAcrossAllItsItems() {
        TL_textWithEntities body = new TL_textWithEntities();
        ForwardCopyLayout.appendBody(body, "", null, null, false);
        ForwardCopyLayout.appendBody(body, "Вторая 🌊", null, null, false);
        TLRPC.TL_messageEntityBold bold = new TLRPC.TL_messageEntityBold();
        bold.length = 6;
        ForwardCopyLayout.appendBody(body, "Третья", Collections.singletonList(bold), null, false);
        for (int count : new int[]{1, 4}) {
            List<Part> parts = layout(Kind.VISUAL, count, body, 4096, 1024, true);
            assertEquals(1, parts.size());
            Part album = parts.get(0);
            assertEquals(Kind.VISUAL, album.kind);
            assertFalse(album.captionAbove);
            assertEquals(count, album.messageCount());
            TL_textWithEntities caption = onWire(album.content);
            assertEquals("Переслано от Канал 🌊\nВторая 🌊\n\nТретья", caption.text);
            assertEquals(channel.text, range(caption, 0));
            assertEquals("Канал 🌊", range(caption, 1));
            assertSame(caption.entities.get(1), ForwardCopyLayout.findSource(caption.text, caption.entities, "Forwarded from"));
            assertTrue(caption.entities.get(2) instanceof TLRPC.TL_messageEntityBlockquote);
            assertEquals("Вторая 🌊\n\nТретья", range(caption, 2));
            assertEquals("Третья", range(caption, 3));
            assertEquals(0, bold.offset);
        }
    }

    @Test public void documentsCanCarryTheSourceAndTheCaptionWithoutAnExtraMessage() {
        TL_textWithEntities body = new TL_textWithEntities();
        body.text = "A document caption";
        for (int count : new int[]{1, 3}) {
            List<Part> parts = layout(Kind.DOCUMENT, count, body, 4096, 1024, true);
            assertEquals(1, parts.size());
            assertEquals(count, parts.get(0).messageCount());
            assertEquals(channel.text + "\n" + body.text, parts.get(0).content.text);
            assertEquals(body.text, range(parts.get(0).content, 1));
        }
    }

    @Test public void barePhotoAndAlbumCanUseOneCaptionAboveAndNoEmptyQuote() {
        for (int count : new int[]{1, 5}) {
            List<Part> parts = layout(Kind.VISUAL, count, new TL_textWithEntities(), 4096, 1024, true);
            assertEquals(1, parts.size());
            assertTrue(parts.get(0).captionAbove);
            assertEquals(1, parts.get(0).content.entities.size());
            assertEquals("Переслано от Канал 🌊", parts.get(0).content.text);
            assertEquals("Канал 🌊", range(parts.get(0).content, 0));
            assertEquals(count, parts.get(0).messageCount());
            TL_textWithEntities received = onWire(parts.get(0).content);
            assertSame(received.entities.get(0), ForwardCopyLayout.findSource(received.text, received.entities, "Forwarded from"));
            assertEquals(8, ForwardSourceLink.parse(received.entities.get(0).url).messageId);
        }
        List<Part> secret = layout(Kind.VISUAL, 1, new TL_textWithEntities(), 4096, 1024, false);
        assertEquals(Kind.TEXT, secret.get(0).kind);
        assertEquals(Kind.VISUAL, secret.get(1).kind);
        assertFalse(secret.get(1).captionAbove);
        assertTrue(secret.get(1).content.text.isEmpty());
    }

    @Test public void longCaptionFollowsMediaWithoutLosingSurrogatesTextOrLinks() {
        String original = "🌊🌊🌊🎉🎉🎉🌊🌊";
        TLRPC.TL_messageEntityTextUrl link = new TLRPC.TL_messageEntityTextUrl();
        link.offset = 6;
        link.length = 6;
        link.url = "https://example.com";
        TL_textWithEntities body = new TL_textWithEntities();
        ForwardCopyLayout.appendBody(body, original, Collections.singletonList(link), null, false);
        int captionLimit = channel.text.codePointCount(0, channel.text.length()) + 1 + 3;
        List<Part> parts = layout(Kind.VISUAL, 2, body, 4, captionLimit, true);
        assertEquals(Kind.VISUAL, parts.get(0).kind);
        TL_textWithEntities caption = onWire(parts.get(0).content);
        assertEquals(channel.text + "\n🌊🌊🌊", caption.text);
        assertEquals(captionLimit, caption.text.codePointCount(0, caption.text.length()));
        StringBuilder reconstructed = new StringBuilder(range(caption, 2));
        int links = 0;
        for (Part part : parts.subList(1, parts.size())) {
            assertEquals(Kind.TEXT, part.kind);
            TL_textWithEntities received = onWire(part.content);
            assertTrue(received.text.codePointCount(0, received.text.length()) <= 4);
            reconstructed.append(range(received, 0));
            if (received.entities.size() > 1) {
                assertEquals("🎉🎉🎉", range(received, 1));
                links++;
            }
        }
        assertEquals(original, reconstructed.toString());
        assertEquals(1, links);
    }

    @Test public void nativeVideoSeparatesSourceFromQuotedBodyWithoutChangingUtf16Offsets() {
        TL_textWithEntities source = ForwardCopyLayout.channelHeader("Forwarded from", "kraydan 🎥", "kraydan", 73, 8);
        TL_textWithEntities body = new TL_textWithEntities();
        TLRPC.TL_messageEntityTextUrl link = new TLRPC.TL_messageEntityTextUrl();
        link.url = "https://example.com";
        link.offset = "🌊 ".length();
        link.length = "ссылка".length();
        ForwardCopyLayout.appendBody(body, "🌊 ссылка", Collections.singletonList(link), null, false);
        List<Part> parts = new ArrayList<>();
        ForwardCopyLayout.layoutPost(parts, Kind.VISUAL, Collections.singletonList(null), source, body, 4096, 1024, true);
        assertEquals(1, parts.size());
        Part video = parts.get(0);
        assertEquals(1, video.messageCount());
        assertFalse(video.captionAbove);
        TL_textWithEntities caption = onWire(video.content);
        Collections.reverse(caption.entities);
        int start = ForwardCopyLayout.captionBodyStart(caption.text, caption.entities, FROM);
        assertEquals(source.text.length() + 1, start);
        assertEquals(source.text, caption.text.substring(0, start - 1));
        assertEquals(body.text, caption.text.substring(start));
        assertEquals("ссылка", range(caption, 0));
        assertEquals(start + link.offset, caption.entities.get(0).offset);
        assertTrue(caption.entities.get(1) instanceof TLRPC.TL_messageEntityBlockquote);
        assertEquals(body.text, range(caption, 1));
        assertEquals(8, ForwardSourceLink.parse(ForwardCopyLayout.findSource(caption.text, caption.entities, FROM).url).messageId);
    }

    @Test public void nativeHiddenAuthorHasAHeaderButNoLinkAndOnlyMarkedCaptionsSplit() {
        TL_textWithEntities source = ForwardCopyLayout.header(FROM, "Скрытый автор", null);
        TL_textWithEntities body = new TL_textWithEntities();
        body.text = "Подпись";
        List<Part> parts = new ArrayList<>();
        ForwardCopyLayout.layoutPost(parts, Kind.VISUAL, Collections.singletonList(null), source, body, 4096, 1024, true);
        assertEquals(1, parts.size());
        TL_textWithEntities caption = onWire(parts.get(0).content);
        assertEquals(source.text.length() + 1, ForwardCopyLayout.captionBodyStart(caption.text, caption.entities, "Forwarded from"));
        assertNull(ForwardCopyLayout.findSource(caption.text, caption.entities, FROM));
        assertEquals(0, ForwardCopyLayout.captionBodyStart(caption.text, caption.entities.subList(1, 2), FROM));
        assertEquals(0, ForwardCopyLayout.captionBodyStart(caption.text.replace(FROM, "Источник:  "), caption.entities, FROM));
    }

    @Test public void identityComesFromTheVisibleOriginAndNeverFromTheForwarderOfAHiddenPost() {
        TLRPC.Message m = new TLRPC.TL_message();
        m.peer_id = new TLRPC.TL_peerChannel();
        m.peer_id.channel_id = 700;
        m.from_id = new TLRPC.TL_peerUser();
        m.from_id.user_id = 42;
        assertEquals(42, ForwardCopyLayout.sourceId(m, 99));
        m.post = true;
        assertEquals(-700, ForwardCopyLayout.sourceId(m, 99));
        m.fwd_from = new TLRPC.TL_messageFwdHeader();
        m.fwd_from.from_name = "Автор";
        assertEquals(0, ForwardCopyLayout.sourceId(m, 99));
        TL_textWithEntities hidden = onWire(ForwardCopyLayout.header(FROM, m.fwd_from.from_name, null));
        assertEquals("Переслано от Автор", hidden.text);
        assertTrue(hidden.entities.isEmpty());
        m.fwd_from.from_id = new TLRPC.TL_peerChannel();
        m.fwd_from.from_id.channel_id = 73;
        m.fwd_from.channel_post = 8;
        assertEquals(-73, ForwardCopyLayout.sourceId(m, 99));
        TL_textWithEntities privateChannel = onWire(ForwardCopyLayout.channelHeader(FROM, "Канал", null, 73, 8));
        assertEquals("tg://privatepost?channel=73&post=8", privateChannel.entities.get(0).url);
        assertEquals("Канал", range(privateChannel, 0));
        TLRPC.TL_inputUser user = new TLRPC.TL_inputUser();
        user.user_id = 42;
        TL_textWithEntities name = onWire(ForwardCopyLayout.userHeader(FROM, "Имя", null, 42, user));
        assertEquals(42, ((TLRPC.TL_inputMessageEntityMentionName) name.entities.get(0)).user_id.user_id);
        assertEquals("Имя", range(name, 0));
        assertSame(name.entities.get(0), ForwardCopyLayout.findSource(name.text, name.entities, FROM));
        TL_textWithEntities byId = onWire(ForwardCopyLayout.userHeader(FROM, "Имя", null, 42, null));
        assertEquals("tg://user?id=42", byId.entities.get(0).url);
        assertEquals("Имя", range(byId, 0));
    }

    @Test public void sourceIsRecognizedAcrossSenderLanguagesAndKeepsTheExactPrivateTarget() {
        for (String label : Arrays.asList("Forwarded from", FROM, "Reenviado de", "Przekazano od", "转发自", "مُعاد توجيهها من")) {
            String name = "🌊 قناة · Канал";
            for (TL_textWithEntities source : Arrays.asList(ForwardCopyLayout.channelHeader(label, name, null, 73, 8),
                    ForwardCopyLayout.channelHeader(label, name, null, 73, 0), ForwardCopyLayout.userHeader(label, name, null, 42, null))) {
                TL_textWithEntities received = onWire(source);
                TLRPC.MessageEntity match = ForwardCopyLayout.findSource(received.text, received.entities, "My language pack");
                assertSame(received.entities.get(0), match);
                assertEquals(name, received.text.substring(match.offset, match.offset + match.length));
                assertEquals(source.entities.get(0).url, match.url);
            }
        }
    }

    @Test public void receivedNamedMentionUsesTheUserInTheEntity() {
        TL_textWithEntities header = ForwardCopyLayout.header(FROM, "Имя 🌊", new TLRPC.TL_messageEntityMentionName());
        ((TLRPC.TL_messageEntityMentionName) header.entities.get(0)).user_id = 7123456789L;
        TL_textWithEntities received = onWire(header);
        TLRPC.MessageEntity source = ForwardCopyLayout.findSource(received.text, received.entities, "Forwarded from");
        assertSame(received.entities.get(0), source);
        assertEquals(7123456789L, ((TLRPC.TL_messageEntityMentionName) source).user_id);
    }

    @Test public void legacyHeadingsStillDecorateWithoutInventingAMessageNumber() {
        for (String url : Arrays.asList("https://t.me/dive", "tg://openmessage?chat_id=73", "tg://user?id=42", "https://t.me/c/73/8")) {
            channel.entities.get(0).url = url;
            TL_textWithEntities received = onWire(channel);
            assertSame(received.entities.get(0), ForwardCopyLayout.findSource(received.text, received.entities, FROM));
            ForwardSourceLink link = ForwardSourceLink.parse(url);
            assertEquals(url.endsWith("/8") ? 8 : 0, link == null ? 0 : link.messageId);
        }
    }

    @Test public void ordinaryLinksHiddenSourcesAndPartialOrStyledHeadersStayOrdinary() {
        TL_textWithEntities normal = onWire(ForwardCopyLayout.channelHeader("Читайте также:", "Новости", "news", 1, 1));
        assertNull(ForwardCopyLayout.findSource(normal.text, normal.entities, FROM));
        assertNull(ForwardCopyLayout.findSource(channel.text, Collections.emptyList(), FROM));
        assertNull(ForwardCopyLayout.findSource(channel.text + " ещё", channel.entities, FROM));
        assertNull(ForwardCopyLayout.findSource(channel.text + "\nНе цитата", channel.entities, FROM));
        TLRPC.TL_messageEntityBlockquote quote = new TLRPC.TL_messageEntityBlockquote();
        quote.offset = channel.text.length() + 1;
        quote.length = 3;
        assertNull(ForwardCopyLayout.findSource(channel.text + "\n1234", Arrays.asList(quote, channel.entities.get(0)), FROM));
        TLRPC.TL_messageEntitySpoiler spoiler = new TLRPC.TL_messageEntitySpoiler();
        spoiler.length = channel.text.length();
        assertNull(ForwardCopyLayout.findSource(channel.text, Arrays.asList(channel.entities.get(0), spoiler), FROM));
        for (String url : Arrays.asList("https://example.org/news", "https://t.me.example.org/news", "https://t.me/+invite", "https://t.me/news?start=123", "https://t.me/c/1/0", "tg://user?id=0")) {
            channel.entities.get(0).url = url;
            TL_textWithEntities received = onWire(channel);
            assertNull(ForwardCopyLayout.findSource(received.text, received.entities, FROM));
        }
    }

    private List<Part> layout(Kind kind, int count, TL_textWithEntities body, int messageLimit, int captionLimit, boolean canInvert) {
        List<Part> parts = new ArrayList<>();
        ForwardCopyLayout.layoutPost(parts, kind, Collections.<MessageObject>nCopies(count, null), channel, body, messageLimit, captionLimit, canInvert);
        return parts;
    }

    private static String range(TL_textWithEntities text, int i) {
        TLRPC.MessageEntity entity = text.entities.get(i);
        return text.text.substring(entity.offset, entity.offset + entity.length);
    }

    private static TL_textWithEntities onWire(TL_textWithEntities value) {
        SerializedData output = new SerializedData();
        value.serializeToStream(output);
        SerializedData input = new SerializedData(output.toByteArray());
        // Read the wire fields directly: TL_textWithEntities.readParams also invokes the Android application singleton.
        assertEquals(TL_textWithEntities.constructor, input.readInt32(true));
        TL_textWithEntities received = new TL_textWithEntities();
        received.text = input.readString(true);
        received.entities = Vector.deserialize(input, TLRPC.MessageEntity::TLdeserialize, true);
        return received;
    }
}
