package tw.nekomimi.nekogram.helpers;

import org.telegram.tlgen.*;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A native Telegram link on the source name. Only ExteraDive interprets its extra source metadata. */
final class ForwardSourceLink {
    private static final String NAME = "[A-Za-z][A-Za-z0-9_]{0,31}";
    private static final String ID = "[1-9][0-9]{0,18}";
    private static final String MID = "[1-9][0-9]{0,9}";
    private static final String HASH = "[0-9a-f]{32}";
    private static final Pattern PROFILE = Pattern.compile("https://t\\.me/(" + NAME + ")\\?profile|tg://user\\?id=(" + ID + ")");
    private static final String POST_SOURCE = "(" + ID + ")(?::(" + ID + ")(?::(" + NAME + "))?)?";
    private static final Pattern POST = Pattern.compile("https://t\\.me/(?:c/(" + ID + ")|(" + NAME + "))/(" + MID + ")"
            + "(?:(?:\\?ed1=|#ed1:)" + POST_SOURCE + ")?");
    private static final Pattern LEGACY_TG_POST = Pattern.compile("tg://(?:privatepost\\?channel=(" + ID + ")|resolve\\?domain=(" + NAME + "))&post=(" + MID + ")"
            + "(?:&ed1=" + POST_SOURCE + ")?");
    private static final Pattern LOCAL = Pattern.compile("(?:https://t\\.me/(" + NAME + ")(?:\\?profile)?|tg://openmessage\\?user_id=(" + ID + "))"
            + "#ed1:(?:g(" + ID + ")|d(" + HASH + ")):(" + HASH + "):(" + MID + "):(" + MID + "):(" + HASH + "):(" + ID + ")");

    final long chatId, authorId;
    final String chatUsername, authorUsername, ownerTag, privatePeerTag, fingerprint;
    final int messageId, date;

    private ForwardSourceLink(long chatId, String chatUsername, int messageId, long authorId, String authorUsername,
                              String ownerTag, String privatePeerTag, int date, String fingerprint) {
        this.chatId = chatId;
        this.chatUsername = chatUsername;
        this.messageId = messageId;
        this.authorId = authorId;
        this.authorUsername = authorUsername;
        this.ownerTag = ownerTag;
        this.privatePeerTag = privatePeerTag;
        this.date = date;
        this.fingerprint = fingerprint;
    }

    static String post(long chatId, String username, int postId, long authorId, String authorUsername) {
        boolean isPublic = username != null && username.matches(NAME);
        String link = "https://t.me/" + (isPublic ? username : "c/" + chatId) + "/" + postId;
        // The path addresses the actual post in other clients. Keep the stable chat ID and
        // author fallback in a query parameter: some clients don't recognize a post with a fragment.
        if (isPublic || authorId > 0) link += "?ed1=" + chatId;
        if (authorId > 0) link += ":" + authorId + (authorUsername != null && authorUsername.matches(NAME) ? ":" + authorUsername : "");
        return link;
    }

    static final class Post {
        final long chatId;
        final int id;
        Post(TLGen_Peer peer, int id) { this.chatId = peer.channel_id; this.id = id; }

        long fallbackUser(TLRPC.Message m, TLGen_Chat sourceChat, long author) {
            boolean group = sourceChat != null ? ChatObject.isMegagroup(sourceChat)
                    : !m.post && m.peer_id != null && m.peer_id.channel_id == chatId;
            return group && author > 0 ? author : 0;
        }
    }

    // A channel_post belongs to its forward origin, not to the chat containing the forward.
    static Post postOf(TLRPC.Message m) {
        TLGen_MessageFwdHeader fwd = m.fwd_from;
        if (fwd != null && fwd.channel_post > 0 && fwd.from_id instanceof TLGen_Peer_peerChannel) return new Post(fwd.from_id, fwd.channel_post);
        if (fwd != null && fwd.saved_from_msg_id > 0 && fwd.saved_from_peer instanceof TLGen_Peer_peerChannel) return new Post(fwd.saved_from_peer, fwd.saved_from_msg_id);
        return m.id > 0 && m.peer_id instanceof TLGen_Peer_peerChannel ? new Post(m.peer_id, m.id) : null;
    }

    static String local(TLRPC.Message m, long owner, long author, String username) {
        TLGen_Peer origin = m.peer_id;
        long dialog = MessageObject.getDialogId(m);
        int id = m.id, date = m.date;
        long sender = sender(m, owner);
        TLGen_MessageFwdHeader fwd = m.fwd_from;
        // Only the account that saved it can vouch for a non-channel saved_from_msg_id.
        if (dialog == owner && fwd != null && fwd.saved_from_msg_id > 0 && fwd.date > 0
                && (fwd.saved_from_peer instanceof TLGen_Peer_peerChat || fwd.saved_from_peer instanceof TLGen_Peer_peerUser)) {
            origin = fwd.saved_from_peer;
            dialog = MessageObject.getPeerId(origin);
            id = fwd.saved_from_msg_id;
            date = fwd.saved_date > 0 ? fwd.saved_date : fwd.date;
            sender = fwd.saved_from_id != null ? MessageObject.getPeerId(fwd.saved_from_id) : fwd.saved_out ? owner : author;
        }
        if (id <= 0 || date <= 0 || owner <= 0 || author <= 0 || dialog == 0) return null;
        String peer;
        if (origin instanceof TLGen_Peer_peerChat && dialog == -origin.chat_id) peer = "g" + origin.chat_id;
        else if (origin instanceof TLGen_Peer_peerUser && dialog > 0) peer = "d" + accountTag(dialog, date, id);
        else return null;
        // PM/basic-group IDs are account-local. Other clients get a chat link instead of a
        // profile or a different account's message ID, including if a saved copy is forwarded.
        String base = username != null && username.matches(NAME) ? "https://t.me/" + username : "tg://openmessage?user_id=" + author;
        return base + "#ed1:" + peer + ":" + accountTag(owner, date, id) + ":" + id + ":" + date + ":" + fingerprint(m, sender, author) + ":" + author;
    }

    static ForwardSourceLink parse(String url) {
        if (url == null || url.length() > 280) return null;
        try {
            Matcher p = (url.startsWith("tg://") ? LEGACY_TG_POST : POST).matcher(url);
            if (p.matches()) {
                long id = number(p.group(1)), stableId = number(p.group(4));
                if (id != 0 && stableId != 0 && id != stableId) return null;
                return new ForwardSourceLink(id != 0 ? id : stableId, p.group(2), Integer.parseInt(p.group(3)),
                        number(p.group(5)), p.group(6), null, null, 0, null);
            }
            Matcher l = LOCAL.matcher(url);
            if (l.matches()) {
                long author = number(l.group(9));
                if (l.group(2) != null && number(l.group(2)) != author) return null;
                return new ForwardSourceLink(number(l.group(3)), null, Integer.parseInt(l.group(6)), author, l.group(1),
                        l.group(5), l.group(4), Integer.parseInt(l.group(7)), l.group(8));
            }
            Matcher user = PROFILE.matcher(url);
            if (user.matches()) return profile(number(user.group(2)), user.group(1));
        } catch (NumberFormatException ignored) { /* Out-of-range wire IDs aren't links to messages. */ }
        return null;
    }

    private static long number(String s) { return s == null ? 0 : Long.parseLong(s); }

    static ForwardSourceLink profile(long id, String username) {
        return new ForwardSourceLink(0, null, 0, id, username, null, null, 0, null);
    }

    boolean isPost() { return messageId != 0 && ownerTag == null; }

    boolean isOwner(long id) { return id > 0 && ownerTag != null && ownerTag.equals(accountTag(id, date, messageId)); }

    boolean isPrivatePeer(long id) { return id > 0 && privatePeerTag != null && privatePeerTag.equals(accountTag(id, date, messageId)); }

    boolean isOwnersMessage(TLRPC.Message m) {
        if (!isMessage(m) || m.id != messageId || m.date != date) return false;
        long did = MessageObject.getDialogId(m);
        return privatePeerTag == null ? m.peer_id instanceof TLGen_Peer_peerChat && did == -chatId
                : m.peer_id instanceof TLGen_Peer_peerUser && isPrivatePeer(did);
    }

    TLRPC.Message findInHistory(List<TLRPC.Message> page, long self, long dialog, int limit) {
        if (page.isEmpty() || (privatePeerTag == null ? dialog != -chatId : !isPrivatePeer(self) || !isOwner(dialog))) return null;
        // If even the oldest entry is still within the same second, a duplicate might be just off-page.
        if (page.size() >= limit && page.get(page.size() - 1).date >= date) return null;
        TLRPC.Message found = null;
        for (TLRPC.Message m : page) {
            if (isMessage(m) && (privatePeerTag == null ? m.peer_id instanceof TLGen_Peer_peerChat : m.peer_id instanceof TLGen_Peer_peerUser)
                    && m.date == date && MessageObject.getDialogId(m) == dialog && fingerprint.equals(fingerprint(m, sender(m, self), ForwardCopyLayout.sourceId(m, self)))) {
                if (found != null) return null;
                found = m;
            }
        }
        return found;
    }

    static boolean isMessage(TLRPC.Message m) {
        return m != null && m.id > 0 && m.peer_id != null && !(m instanceof TLRPC.TL_messageEmpty);
    }

    private static String accountTag(long id, int date, int mid) { return hash(id + ":" + date + ":" + mid); }

    private static long sender(TLRPC.Message m, long self) {
        return m.from_id != null ? MessageObject.getPeerId(m.from_id) : m.out ? self : MessageObject.getDialogId(m);
    }

    private static String fingerprint(TLRPC.Message m, long sender, long author) {
        TLRPC.MessageMedia media = m.media;
        long mediaId = media != null && media.document != null ? media.document.id : media != null && media.photo != null ? media.photo.id : 0;
        return hash(sender + ":" + author + ":" + mediaId + ":" + (m.message == null ? "" : m.message));
    }

    private static String hash(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(32);
            for (int i = 0; i < 16; i++) out.append(Character.forDigit((bytes[i] & 255) >>> 4, 16)).append(Character.forDigit(bytes[i] & 15, 16));
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
