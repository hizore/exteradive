package tw.nekomimi.nekogram.helpers;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.TLRPC.TL_textWithEntities;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

import app.exteraless.chats.LinkedCustomEmoji;

/** The actual outgoing messages, in recipient order. An album owns one source and one body. */
final class ForwardCopyLayout {
    enum Kind { TEXT, VISUAL, DOCUMENT, ROUND, STICKER, WEB_PREVIEW }

    static final class Part {
        final Kind kind;
        final List<MessageObject> items;
        final TL_textWithEntities content; // Null only for a rich visual with no native caption backup.
        final boolean captionAbove;
        final ForwardRichSource richSource;

        Part(Kind kind, List<MessageObject> items, TL_textWithEntities content, boolean captionAbove) {
            this(kind, items, content, captionAbove, null);
        }

        Part(Kind kind, List<MessageObject> items, TL_textWithEntities content, boolean captionAbove, ForwardRichSource richSource) {
            this.kind = kind;
            this.items = items;
            this.content = content;
            this.captionAbove = captionAbove;
            this.richSource = richSource;
        }

        int messageCount() {
            return Math.max(1, items.size());
        }
    }

    static ArrayList<Part> plan(AccountInstance account, List<MessageObject> selected, long target) {
        MessagesController controller = account.getMessagesController();
        boolean encrypted = DialogObject.isEncryptedDialog(target);
        boolean premium = account.getUserConfig().isPremium();
        boolean targetIsChat = DialogObject.isChatDialog(target);
        TLRPC.Chat targetChat = targetIsChat ? controller.getChat(-target) : null;
        int richLimit = controller.richEditorAllowed() && controller.config.richMessageMaxBlocks.get() >= 2
                && controller.config.richMessageMaxDepth.get() >= 2 ? controller.config.richMessageLengthLimit.get() : 0;
        String label = LocaleController.getString(R.string.ForwardCopyFrom);
        ArrayList<Part> parts = new ArrayList<>();
        for (int start = 0, end; start < selected.size(); start = end) {
            MessageObject first = selected.get(start);
            Kind kind = kindOf(first);
            long groupId = first.getGroupIdForUse();
            end = start + 1;
            if ((kind == Kind.VISUAL || kind == Kind.DOCUMENT) && groupId != 0) {
                while (end < selected.size()) {
                    MessageObject next = selected.get(end);
                    if (next.getGroupIdForUse() != groupId || next.getDialogId() != first.getDialogId() || kindOf(next) != kind) break;
                    end++;
                }
            }
            List<MessageObject> items = new ArrayList<>(selected.subList(start, end));
            TL_textWithEntities body = new TL_textWithEntities();
            for (MessageObject item : items) {
                TLRPC.Message message = item.messageOwner;
                String restriction = controller.getRestrictionReason(message.restriction_reason);
                if (!empty(restriction)) {
                    appendBody(body, restriction, null, controller, encrypted);
                } else if (!empty(message.message)) {
                    // Entity offsets refer to the wire text, not the translated/rendered caption.
                    appendBody(body, message.message, message.entities, controller, encrypted);
                } else {
                    CharSequence visible = ChatActivity.getMessageCaption(item, null, null);
                    if (visible == null && kind == Kind.TEXT) visible = item.messageText;
                    if (visible != null) appendBody(body, visible.toString(), null, controller, encrypted);
                }
            }
            // The compatibility encoding for custom emoji can expand the wire text. Apply it
            // before measuring captions or building quote ranges, just as the send pipeline will.
            for (TLRPC.MessageEntity entity : body.entities) {
                if (entity instanceof TLRPC.TL_messageEntityCustomEmoji) {
                    body.text = LinkedCustomEmoji.replaceTextForSend(account.getCurrentAccount(), target, body.text, body.entities).toString();
                    break;
                }
            }
            TL_textWithEntities source = source(account, first, encrypted, label);
            ForwardRichSource richSource = ForwardRichSource.create(source, label, premium,
                    encrypted || DialogObject.isEncryptedDialog(first.getDialogId()), account.getUserConfig().getClientUserId());
            boolean richVisual = richSource != null && richLimit > 0 && kind == Kind.VISUAL && items.size() == 1
                    && controller.config.richMessageMaxMedia.get() >= 1 && ForwardRichSource.canAttachVisual(first)
                    && (!targetIsChat || targetChat != null && ChatObject.canSendPlain(targetChat)
                        && (first.isPhoto() ? ChatObject.canSendPhoto(targetChat) : ChatObject.canSendVideo(targetChat)));
            layoutPost(parts, kind, items, source, body, controller.getMaxMessageLength(), controller.getCaptionMaxLengthLimit(),
                    !encrypted, richSource, richLimit, richVisual);
        }
        return parts;
    }

    private static Kind kindOf(MessageObject item) {
        if (MessageHelper.isWebPageMessage(item)) {
            TLRPC.WebPage page = MessageObject.getMedia(item.messageOwner).webpage;
            return page != null && !empty(page.url) && !empty(item.messageOwner.message) ? Kind.WEB_PREVIEW : Kind.TEXT;
        }
        if (item.isAnimatedEmoji()) return Kind.TEXT;
        if (item.isSticker() || item.isAnimatedSticker()) return Kind.STICKER;
        if (item.isRoundVideo()) return Kind.ROUND;
        if (item.isPhoto() || item.isVideo()) return Kind.VISUAL;
        return item.getDocument() != null ? Kind.DOCUMENT : Kind.TEXT;
    }

    static void layoutPost(List<Part> out, Kind kind, List<MessageObject> items, TL_textWithEntities source,
                           TL_textWithEntities body, int textLimit, int captionLimit, boolean canInvert) {
        layoutPost(out, kind, items, source, body, textLimit, captionLimit, canInvert, null);
    }

    static void layoutPost(List<Part> out, Kind kind, List<MessageObject> items, TL_textWithEntities source,
                            TL_textWithEntities body, int textLimit, int captionLimit, boolean canInvert, ForwardRichSource richSource) {
        layoutPost(out, kind, items, source, body, textLimit, captionLimit, canInvert, richSource, textLimit, true);
    }

    static void layoutPost(List<Part> out, Kind kind, List<MessageObject> items, TL_textWithEntities source,
                           TL_textWithEntities body, int textLimit, int captionLimit, boolean canInvert, ForwardRichSource richSource,
                           int richLimit, boolean richVisual) {
        final int length = body.text.codePointCount(0, body.text.length());
        textLimit = Math.max(1, textLimit);
        final int sourceLength = source.text.codePointCount(0, source.text.length());
        final boolean quoteBody = richSource == null;
        final int combinedLength = sourceLength + (length == 0 ? 0 : 1 + length);
        if (richSource != null && source.text.length() + body.text.length() <= richLimit) {
            if (kind == Kind.TEXT && richSource.addBody(body)) {
                out.add(new Part(Kind.TEXT, Collections.emptyList(), source, false, richSource));
                return;
            }
            if (kind == Kind.VISUAL && items.size() == 1 && richVisual && richSource.setCaption(body)) {
                // The native backup is also one message. Never submit a heading on its own if the upload fails.
                TL_textWithEntities backup = combinedLength <= captionLimit ? copyBody(body, 0, body.text.length(), source, false, true) : null;
                out.add(new Part(kind, items, backup, length == 0, richSource));
                return;
            }
        }
        if (kind == Kind.TEXT && sourceLength <= textLimit && (canInvert || combinedLength <= textLimit)) {
            int end = bodyEnd(body, textLimit - sourceLength - 1);
            addText(out, copyBody(body, 0, end, source, quoteBody));
            addBodyText(out, body, end, textLimit, quoteBody);
            return;
        }
        if (canInvert && (kind == Kind.VISUAL || kind == Kind.DOCUMENT) && sourceLength <= captionLimit) {
            int end = bodyEnd(body, captionLimit - sourceLength - 1);
            out.add(new Part(kind, items, copyBody(body, 0, end, source, quoteBody, kind == Kind.VISUAL), kind == Kind.VISUAL && end == 0));
            addBodyText(out, body, end, textLimit, quoteBody);
            return;
        }
        if (canInvert && kind == Kind.WEB_PREVIEW && length > 0 && sourceLength < textLimit - 1) {
            int end = bodyEnd(body, textLimit - sourceLength - 1);
            if (end > 0) {
                out.add(new Part(kind, items, copyBody(body, 0, end, source, quoteBody), true));
                addBodyText(out, body, end, textLimit, quoteBody);
                return;
            }
        }
        // Stickers, round videos and the old secret-chat layout have no suitable caption slot.
        out.add(new Part(Kind.TEXT, Collections.emptyList(), source, false, source.text.length() <= richLimit ? richSource : null));
        if (kind == Kind.TEXT && length == 0) {
            return;
        }
        if (kind == Kind.WEB_PREVIEW && length > 0) {
            int end = splitEnd(body, 0, textLimit);
            out.add(new Part(kind, items, copyBody(body, 0, end, null, quoteBody), true));
            addBodyText(out, body, end, textLimit, quoteBody);
            return;
        }
        if (kind != Kind.TEXT) {
            boolean captionVisible = kind == Kind.VISUAL || kind == Kind.DOCUMENT && items.size() == 1;
            if (captionVisible && length > 0 && length <= captionLimit) {
                out.add(new Part(kind, items, copyBody(body, 0, body.text.length(), null, quoteBody), false));
                return;
            }
            out.add(new Part(kind, items, new TL_textWithEntities(), false));
        }
        addBodyText(out, body, 0, textLimit, quoteBody);
    }

    private static int bodyEnd(TL_textWithEntities body, int limit) {
        if (limit <= 0) return 0;
        int end = splitEnd(body, 0, limit);
        // Don't cut the first link or emoji just to squeeze part of it into the caption.
        for (TLRPC.MessageEntity entity : body.entities) {
            if (entity.offset == 0 && entity.length > end && isAtomic(entity)) return 0;
        }
        return end;
    }

    private static void addText(List<Part> out, TL_textWithEntities text) {
        out.add(new Part(Kind.TEXT, Collections.emptyList(), text, false));
    }

    private static void addBodyText(List<Part> out, TL_textWithEntities body, int start, int limit, boolean quoteBody) {
        while (start < body.text.length()) {
            int end = splitEnd(body, start, limit);
            addText(out, copyBody(body, start, end, null, quoteBody));
            start = end;
        }
    }

    private static int splitEnd(TL_textWithEntities body, int start, int limit) {
        String text = body.text;
        if (text.codePointCount(start, text.length()) <= limit) return text.length();
        int end = text.offsetByCodePoints(start, limit);
        // Keep a link or custom emoji in one message whenever it fits in the next one.
        for (TLRPC.MessageEntity entity : body.entities) {
            if (entity.offset > start && entity.offset < end && entity.offset + entity.length > end && isAtomic(entity)) {
                end = entity.offset;
            }
        }
        return end;
    }

    private static boolean isAtomic(TLRPC.MessageEntity entity) {
        return entity instanceof TLRPC.TL_messageEntityCustomEmoji || entity instanceof TLRPC.TL_messageEntityTextUrl
                || entity instanceof TLRPC.TL_messageEntityUrl;
    }

    private static TL_textWithEntities copyBody(TL_textWithEntities body, int start, int end, TL_textWithEntities source, boolean quoteBody) {
        return copyBody(body, start, end, source, quoteBody, false);
    }

    private static TL_textWithEntities copyBody(TL_textWithEntities body, int start, int end, TL_textWithEntities source,
                                                 boolean quoteBody, boolean visualCaption) {
        if (source != null && start == end) return source;
        TL_textWithEntities result = new TL_textWithEntities();
        String prefix = source == null ? "" : source.text + "\n";
        result.text = prefix + body.text.substring(start, end);
        if (source != null) {
            if (visualCaption || !quoteBody && !source.entities.isEmpty()) {
                // Mark the source line with standard formatting. Other clients can still read the caption as-is.
                TLRPC.TL_messageEntityItalic heading = new TLRPC.TL_messageEntityItalic();
                heading.length = source.text.length();
                result.entities.add(heading);
            }
            result.entities.addAll(source.entities);
        }
        if (quoteBody) {
            TLRPC.TL_messageEntityBlockquote quote = new TLRPC.TL_messageEntityBlockquote();
            quote.offset = prefix.length();
            quote.length = end - start;
            result.entities.add(quote);
        }
        for (TLRPC.MessageEntity entity : body.entities) {
            // Only the legacy layout adds a wrapper quote, which cannot contain nested quotes.
            if (quoteBody && entity instanceof TLRPC.TL_messageEntityBlockquote) continue;
            int left = Math.max(start, entity.offset), right = Math.min(end, entity.offset + entity.length);
            if (left >= right) continue;
            TLRPC.MessageEntity copy = MessageHelper.copyMessageEntity(entity);
            if (copy == null) continue;
            copy.offset = prefix.length() + left - start;
            copy.length = right - left;
            result.entities.add(copy);
        }
        return result;
    }

    static void appendBody(TL_textWithEntities body, String text, List<TLRPC.MessageEntity> entities, MessagesController controller, boolean encrypted) {
        if (empty(text)) return;
        String separator = body.text.isEmpty() ? "" : "\n\n";
        int offset = body.text.length() + separator.length();
        body.text += separator + text;
        if (entities == null) return;
        for (TLRPC.MessageEntity entity : entities) {
            if (entity == null || entity.offset < 0 || entity.length <= 0 || entity.offset > text.length() - entity.length) continue;
            TLRPC.MessageEntity copy;
            if (entity instanceof TLRPC.TL_messageEntityMentionName) {
                long id = ((TLRPC.TL_messageEntityMentionName) entity).user_id;
                TLRPC.User user = controller.getUser(id);
                copy = profileLink(id, user != null && !encrypted ? controller.getInputUser(user) : null);
            } else {
                copy = MessageHelper.copyMessageEntity(entity);
            }
            if (copy != null) {
                copy.offset = offset + entity.offset;
                copy.length = entity.length;
                body.entities.add(copy);
            }
        }
    }

    static long sourceId(TLRPC.Message message, long selfId) {
        if (message.fwd_from != null) return MessageObject.getPeerId(message.fwd_from.from_id);
        if (message.post && message.peer_id != null && message.peer_id.channel_id != 0) return -message.peer_id.channel_id;
        if (message.from_id != null) return MessageObject.getPeerId(message.from_id);
        if (message.out && message.peer_id != null && message.peer_id.user_id != 0) return selfId;
        return MessageObject.getPeerId(message.peer_id);
    }

    private static TL_textWithEntities source(AccountInstance account, MessageObject item, boolean encrypted, String label) {
        TLRPC.Message message = item.messageOwner;
        MessagesController controller = account.getMessagesController();
        long self = account.getUserConfig().getClientUserId();
        long id = sourceId(message, self);
        TLRPC.MessageFwdHeader fwd = message.fwd_from;
        String forwardedName = fwd == null ? null : fwd.from_name;
        boolean addressable = !item.scheduled && !item.isQuickReply() && !DialogObject.isEncryptedDialog(item.getDialogId()) && !item.isAyuDeleted();
        ForwardSourceLink.Post post = addressable ? ForwardSourceLink.postOf(message) : null;
        TLRPC.Chat postChat = post == null ? null : controller.getChat(post.chatId);
        String postUsername = postChat == null ? null : ChatObject.getPublicUsername(postChat);
        if (id > 0) {
            TLRPC.User user = controller.getUser(id);
            String name = user == null ? forwardedName : ContactsController.formatName(user);
            if (empty(name)) name = LocaleController.getString(R.string.HiddenName);
            String username = user == null ? null : UserObject.getPublicUsername(user);
            if (post != null) {
                long fallback = post.fallbackUser(message, postChat, id);
                return header(label, name, url(ForwardSourceLink.post(post.chatId, postUsername, post.id, fallback, username)));
            }
            String link = addressable ? ForwardSourceLink.local(message, self, id, username) : null;
            if (link != null) return header(label, name, url(link));
            if (user != null && !UserObject.isDeleted(user)) return userHeader(label, name, username, id, encrypted ? null : controller.getInputUser(user));
        } else if (id < 0) {
            TLRPC.Chat chat = controller.getChat(-id);
            if (post != null) {
                String title = chat != null && !empty(chat.title) ? chat.title : !empty(forwardedName) ? forwardedName : LocaleController.getString(R.string.ProfileChannel);
                return channelHeader(label, title, postUsername, post.chatId, post.id);
            }
            if (chat != null && !empty(chat.title)) return channelHeader(label, chat.title, ChatObject.getPublicUsername(chat), -id, 0);
        }
        // A hidden forward only exposes its display name. The chat containing it isn't its author.
        return header(label, empty(forwardedName) ? LocaleController.getString(R.string.AnonymousForward) : forwardedName, null);
    }

    static TL_textWithEntities userHeader(String label, String name, String username, long id, TLRPC.InputUser user) {
        return header(label, name, empty(username) ? profileLink(id, user) : url("https://t.me/" + username + "?profile"));
    }

    static TL_textWithEntities channelHeader(String label, String title, String username, long id, int postId) {
        String link = postId > 0 ? ForwardSourceLink.post(id, username, postId, 0, null)
                : !empty(username) ? "https://t.me/" + username : "tg://openmessage?chat_id=" + id;
        return header(label, title, url(link));
    }

    static TL_textWithEntities header(String label, String name, TLRPC.MessageEntity link) {
        TL_textWithEntities result = new TL_textWithEntities();
        String displayName = name.replace('\n', ' ').replace('\r', ' ');
        result.text = label + " " + displayName;
        if (link != null) {
            // Telegram entity ranges use UTF-16 code units, including when the name contains emoji.
            link.offset = label.length() + 1;
            link.length = displayName.length();
            result.entities.add(link);
        }
        return result;
    }

    // These are wire strings from 1264, not UI translations: the sender can use a different
    // language (or an older version). Also accept the active label from a custom language pack.
    private static final String[] SOURCE_LABELS = {
        "Forwarded from", "Переслано от", "Reenviado de", "Przekazano od", "转发自", "مُعاد توجيهها من"
    };
    private static final Pattern SOURCE_URL = Pattern.compile(
        "https://t\\.me/[A-Za-z][A-Za-z0-9_]{0,31}|tg://openmessage\\?chat_id=[1-9][0-9]{0,18}");

    /** The native caption body starts after a marked source line, even for a hidden author. */
    static int captionBodyStart(String text, List<TLRPC.MessageEntity> entities, String localLabel) {
        if (text == null || entities == null) return 0;
        int end = text.indexOf('\n');
        if (end <= 0 || end + 1 == text.length()) return 0;
        for (TLRPC.MessageEntity e : entities) {
            if (!(e instanceof TLRPC.TL_messageEntityItalic) || e.offset != 0 || e.length != end) continue;
            if (localLabel != null && hasSourcePrefix(text, end, localLabel)) return end + 1;
            for (String known : SOURCE_LABELS) if (hasSourcePrefix(text, end, known)) return end + 1;
            break;
        }
        return 0;
    }

    private static boolean hasSourcePrefix(String text, int end, String label) {
        return !label.isEmpty() && end > label.length() + 1 && text.startsWith(label) && text.charAt(label.length()) == ' ';
    }

    /** Recognize a linked source line, either alone or with an attributed body. */
    static TLRPC.MessageEntity findSource(String text, List<TLRPC.MessageEntity> entities, String localLabel) {
        if (text == null || entities == null || entities.isEmpty()) return null;
        int newline = text.indexOf('\n');
        int end = newline < 0 ? text.length() : newline;
        boolean quotedBody = false;
        boolean markedHeading = false;
        TLRPC.MessageEntity source = null;
        for (TLRPC.MessageEntity e : entities) {
            if (e == null) continue;
            if (e.offset >= end) {
                if (e instanceof TLRPC.TL_messageEntityBlockquote && e.offset == end + 1 && e.length > 0 && e.length == text.length() - e.offset) {
                    quotedBody = true;
                }
                continue;
            }
            if (newline >= 0 && e instanceof TLRPC.TL_messageEntityItalic && e.offset == 0 && e.length == end) {
                if (markedHeading) return null;
                markedHeading = true;
                continue;
            }
            if (source != null || e.offset <= 1 || e.length != end - e.offset || text.charAt(e.offset - 1) != ' ') return null;
            if (e instanceof TLRPC.TL_messageEntityTextUrl) {
                if (e.url == null || !SOURCE_URL.matcher(e.url).matches() && ForwardSourceLink.parse(e.url) == null) return null;
            } else if (e instanceof TLRPC.TL_messageEntityMentionName) {
                if (((TLRPC.TL_messageEntityMentionName) e).user_id <= 0) return null;
            } else if (e instanceof TLRPC.TL_inputMessageEntityMentionName) {
                TLRPC.InputUser user = ((TLRPC.TL_inputMessageEntityMentionName) e).user_id;
                if (user == null || user.user_id <= 0) return null;
            } else {
                return null;
            }
            source = e;
        }
        if (source == null || newline >= 0 && !quotedBody && !markedHeading) return null;
        return isSourceLabel(text.substring(0, source.offset - 1), localLabel) ? source : null;
    }

    static boolean isSourceLabel(String label, String localLabel) {
        if (label.equals(localLabel)) return true;
        for (String known : SOURCE_LABELS) if (label.equals(known)) return true;
        return false;
    }

    static TLRPC.MessageEntity profileLink(long id, TLRPC.InputUser user) {
        if (user == null) return url("tg://user?id=" + id);
        TLRPC.TL_inputMessageEntityMentionName mention = new TLRPC.TL_inputMessageEntityMentionName();
        mention.user_id = user;
        return mention;
    }

    private static TLRPC.TL_messageEntityTextUrl url(String link) {
        TLRPC.TL_messageEntityTextUrl entity = new TLRPC.TL_messageEntityTextUrl();
        entity.url = link;
        return entity;
    }

    private static boolean empty(String value) {
        return value == null || value.isEmpty();
    }
}
