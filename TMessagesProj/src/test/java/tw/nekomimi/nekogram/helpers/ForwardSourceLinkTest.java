package tw.nekomimi.nekogram.helpers;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.net.URI;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class ForwardSourceLinkTest {
    private static final int DATE = 1800000042;
    private static final long A = 7123456789L, B = 8123456790L, GROUP = 12345;

    @Test public void channelPostKeepsItsStablePeerAndNeverFallsBackToAPersonalProfile() {
        TLRPC.Message copy = message(178, channel(200), "forward");
        copy.from_id = user(A);
        copy.fwd_from = new TLRPC.TL_messageFwdHeader();
        copy.fwd_from.from_id = channel(GROUP);
        copy.fwd_from.channel_post = 28;
        copy.fwd_from.saved_from_peer = channel(300);
        copy.fwd_from.saved_from_msg_id = 57;
        ForwardSourceLink.Post post = ForwardSourceLink.postOf(copy);
        assertEquals(GROUP, post.chatId);
        assertEquals(28, post.id);
        TLRPC.Chat source = new TLRPC.TL_channel();
        assertEquals(0, post.fallbackUser(copy, source, A));
        assertEquals(0, post.fallbackUser(copy, null, A));
        for (String username : new String[]{"dive", null}) {
            String url = ForwardSourceLink.post(post.chatId, username, post.id, 0, null);
            URI shareLink = URI.create(url);
            assertEquals("https", shareLink.getScheme());
            assertEquals("t.me", shareLink.getHost());
            assertEquals(username == null ? "/c/12345/28" : "/dive/28", shareLink.getPath());
            assertEquals(username == null ? null : "ed1=12345", shareLink.getRawQuery());
            assertNull(shareLink.getFragment());
            ForwardSourceLink target = ForwardSourceLink.parse(url);
            assertTrue(target.isPost());
            assertEquals(GROUP, target.chatId);
            assertEquals(username, target.chatUsername);
            assertEquals(28, target.messageId);
            assertEquals(0, target.authorId);
        }
        copy.fwd_from.channel_post = 0;
        assertEquals(300, ForwardSourceLink.postOf(copy).chatId);
        assertEquals(57, ForwardSourceLink.postOf(copy).id);
    }

    @Test public void oldAndStandardLinksWithoutExteraMetadataStillResolve() {
        assertEquals(GROUP, ForwardSourceLink.parse("https://t.me/dive/28#ed1:12345").chatId);
        assertEquals(28, ForwardSourceLink.parse("https://t.me/c/12345/28").messageId);
        assertEquals(GROUP, ForwardSourceLink.parse("tg://privatepost?channel=12345&post=28").chatId);
        ForwardSourceLink publicPost = ForwardSourceLink.parse("tg://resolve?domain=dive&post=28");
        assertEquals("dive", publicPost.chatUsername);
        assertEquals(28, publicPost.messageId);
    }

    @Test public void previouslySentLinksKeepTheirAccessFallbacks() {
        for (String url : Arrays.asList("https://t.me/dive/28#ed1:12345:7123456789:anna",
                "tg://resolve?domain=dive&post=28&ed1=12345:7123456789:anna",
                "tg://privatepost?channel=12345&post=28&ed1=12345:7123456789:anna")) {
            ForwardSourceLink target = ForwardSourceLink.parse(url);
            assertNotNull(url, target);
            assertTrue(target.isPost());
            assertEquals(GROUP, target.chatId);
            assertEquals(28, target.messageId);
            assertEquals(A, target.authorId);
            assertEquals("anna", target.authorUsername);
        }
    }

    @Test public void supergroupMessageAndItsUserFallbackAreIndependent() {
        TLRPC.Message m = message(33, channel(GROUP), "text");
        m.from_id = user(A);
        TLRPC.Chat group = new TLRPC.TL_channel();
        group.megagroup = true;
        ForwardSourceLink.Post post = ForwardSourceLink.postOf(m);
        for (String name : new String[]{"groupname", null}) {
            String url = ForwardSourceLink.post(post.chatId, name, post.id,
                    post.fallbackUser(m, group, ForwardCopyLayout.sourceId(m, B)), "anna");
            URI shareLink = URI.create(url);
            assertEquals(name == null ? "/c/12345/33" : "/groupname/33", shareLink.getPath());
            assertEquals("ed1=12345:7123456789:anna", shareLink.getRawQuery());
            assertNull(shareLink.getFragment());
            ForwardSourceLink link = ForwardSourceLink.parse(url);
            assertEquals(GROUP, link.chatId);
            assertEquals(33, link.messageId);
            assertEquals(A, link.authorId);
            assertEquals("anna", link.authorUsername);
        }
    }

    @Test public void privateMessageIsResolvedInTheReadersNamespaceOrToTheRealAuthor() {
        TLRPC.Message sent = message(800, user(B), "🌊");
        sent.out = true; // Telegram can omit from_id in PMs.
        assertNull(ForwardSourceLink.postOf(sent)); // An account-local ID isn't shareable.
        String url = ForwardSourceLink.local(sent, A, A, null);
        ForwardSourceLink link = ForwardSourceLink.parse(url);
        assertTrue(link.isOwner(A));
        assertTrue(link.isOwnersMessage(sent));
        assertFalse(link.isOwnersMessage(message(800, user(999), "🌊")));
        assertTrue(link.isPrivatePeer(B));
        assertFalse(link.isPrivatePeer(999));
        assertEquals(A, link.authorId);
        assertFalse(url.contains(Long.toString(B)));
        TLRPC.Message received = message(19, user(A), "🌊");
        TLRPC.Message collision = message(800, user(A), "другое");
        assertSame(received, link.findInHistory(Arrays.asList(collision, received), B, A, 100));
        assertNull(link.findInHistory(Collections.singletonList(received), 999, A, 100));
        assertNull(link.findInHistory(Collections.singletonList(received), B, 999, 100));
        assertNull(link.findInHistory(Collections.singletonList(collision), B, A, 100));
    }

    @Test public void groupHistoryRequiresOneMatchInTheCorrectPeerAtTheCorrectSecond() {
        TLRPC.Message original = groupMessage(345, "как дела");
        assertNull(ForwardSourceLink.postOf(original));
        ForwardSourceLink link = ForwardSourceLink.parse(ForwardSourceLink.local(original, A, B, "anna_dive"));
        assertEquals(GROUP, link.chatId);
        assertEquals(B, link.authorId);
        TLRPC.Message found = groupMessage(7, "как дела");
        TLRPC.Message edited = groupMessage(345, "другой текст");
        TLRPC.Message otherDate = groupMessage(6, "как дела");
        otherDate.date--;
        assertSame(found, link.findInHistory(Arrays.asList(edited, found, otherDate), B, -GROUP, 3));
        assertNull(link.findInHistory(Collections.singletonList(found), B, -999, 100));
        assertNull(link.findInHistory(Arrays.asList(found, groupMessage(6, "как дела")), B, -GROUP, 100));
        assertNull(link.findInHistory(Arrays.asList(edited, found), B, -GROUP, 2)); // incomplete second
        assertNull(link.findInHistory(Collections.singletonList(otherDate), B, -GROUP, 100));
        found.from_id = user(A);
        assertNull(link.findInHistory(Collections.singletonList(found), B, -GROUP, 100));
    }

    @Test public void savedMessagesUseTheOriginalGroupAndMessageInsteadOfTheSavedCopy() {
        TLRPC.Message saved = message(980, user(A), "🌊");
        saved.out = true;
        saved.date += 80;
        saved.fwd_from = new TLRPC.TL_messageFwdHeader();
        saved.fwd_from.from_id = user(B);
        saved.fwd_from.date = DATE;
        TLRPC.Message original = groupMessage(204, "🌊");
        saved.fwd_from.saved_from_peer = original.peer_id;
        saved.fwd_from.saved_from_msg_id = original.id;
        ForwardSourceLink link = ForwardSourceLink.parse(ForwardSourceLink.local(saved, A, B, "anna"));
        assertTrue(link.isOwnersMessage(original));
        assertFalse(link.isOwnersMessage(saved));
        TLRPC.Message received = groupMessage(80, "🌊");
        assertSame(received, link.findInHistory(Collections.singletonList(received), B, -GROUP, 100));
    }

    @Test public void malformedAddressesCannotRedirectToOtherPeersOrWrappedIds() {
        for (String url : Arrays.asList("https://t.me/c/1/23#ed1:2:33", "https://t.me/channel/2147483648", "https://t.me/c/9223372036854775808/3",
                "https://t.me/c/12/0", "https://example.org/channel/2", "https://t.me/news/8#ed1:42:32:evil/path", "tg://user?id=-12",
                "https://t.me/c/73/8?ed1=74", "https://t.me/dive/8?ed1=73&profile", "https://t.me/dive/8?ed1=73#ed1:74",
                "tg://privatepost?channel=73&post=8&ed1=74", "tg://resolve?domain=dive&post=2147483648", "tg://resolve?domain=dive&post=8&start=foo")) {
            assertNull(url, ForwardSourceLink.parse(url));
        }
        TLRPC.Message m = groupMessage(17, "same");
        String link = ForwardSourceLink.local(m, A, B, null);
        assertNull(ForwardSourceLink.parse(link.replace("user_id=" + B, "user_id=42")));
    }

    @Test public void sharedCopyUsesChatLinkAndStillReadsAlreadySentProfileLinks() {
        TLRPC.Message m = message(21, user(B), "Hi");
        String url = ForwardSourceLink.local(m, A, B, "anna");
        assertEquals("https://t.me/anna", url.substring(0, url.indexOf('#')));
        assertTrue(ForwardSourceLink.parse(url).isOwnersMessage(m));
        assertTrue(ForwardSourceLink.parse(url.replace("#ed1:", "?profile#ed1:")).isOwnersMessage(m));
        assertFalse(url.contains("message_id="));
    }

    private static TLRPC.Message groupMessage(int id, String text) {
        TLRPC.Peer chat = new TLRPC.TL_peerChat();
        chat.chat_id = GROUP;
        TLRPC.Message m = message(id, chat, text);
        m.from_id = user(B);
        return m;
    }

    private static TLRPC.Message message(int id, TLRPC.Peer peer, String text) {
        TLRPC.Message m = new TLRPC.TL_message();
        m.id = id;
        m.date = DATE;
        m.peer_id = peer;
        m.message = text;
        return m;
    }

    private static TLRPC.Peer user(long id) { TLRPC.Peer p = new TLRPC.TL_peerUser(); p.user_id = id; return p; }
    private static TLRPC.Peer channel(long id) { TLRPC.Peer p = new TLRPC.TL_peerChannel(); p.channel_id = id; return p; }
}
