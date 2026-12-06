package tw.nekomimi.nekogram.helpers;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tgnet.tl.TL_keyboard;

import java.text.Bidi;
import java.util.ArrayList;
import java.util.Comparator;

import app.exteraless.chats.LinkedCustomEmoji;

/** Rich representation of the same source heading used by an attributed copy. */
final class ForwardRichSource {
    final TL_iv.RichMessage message = new TL_iv.RichMessage();
    final ArrayList<TLRPC.InputUser> users = new ArrayList<>(1);
    private TL_iv.RichText caption;

    static ForwardRichSource create(TLRPC.TL_textWithEntities source, String label, boolean premium, boolean encrypted, long selfId) {
        if (!premium || encrypted) return null;
        String prefix = label + " ";
        return source.text.length() > prefix.length() && source.text.startsWith(prefix)
                ? new ForwardRichSource(source, prefix.length(), selfId) : null;
    }

    private ForwardRichSource(TLRPC.TL_textWithEntities source, int nameStart, long selfId) {
        TL_iv.textButton button = new TL_iv.textButton();
        button.text = plain(source.text.substring(nameStart));
        button.style = new TL_keyboard.RichButtonStyle();
        button.type = new TL_keyboard.TL_inlineButtonTypeDisabled();

        // Only attach the target the normal heading exposes. A hidden author has no target.
        if (!source.entities.isEmpty()) {
            TLRPC.MessageEntity link = source.entities.get(0);
            if (link instanceof TLRPC.TL_messageEntityTextUrl) {
                TL_keyboard.TL_inlineButtonTypeUrl url = new TL_keyboard.TL_inlineButtonTypeUrl();
                url.url = link.url;
                button.type = url;
            } else if (link instanceof TLRPC.TL_inputMessageEntityMentionName) {
                TLRPC.InputUser user = ((TLRPC.TL_inputMessageEntityMentionName) link).user_id;
                long id = user == null ? 0 : user instanceof TLRPC.TL_inputUserSelf ? selfId : user.user_id;
                if (id > 0) {
                    TL_keyboard.TL_inlineButtonTypeUserProfile profile = new TL_keyboard.TL_inlineButtonTypeUserProfile();
                    profile.user_id = id;
                    button.type = profile;
                    users.add(user);
                }
            }
        }

        TL_iv.textConcat text = new TL_iv.textConcat();
        text.texts.add(plain(source.text.substring(0, nameStart)));
        text.texts.add(button);
        TL_iv.pageBlockParagraph heading = new TL_iv.pageBlockParagraph();
        heading.text = text;
        message.rtl = !new Bidi(source.text, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight();
        message.blocks.add(heading);
    }

    boolean addBody(TLRPC.TL_textWithEntities body) {
        if (body.text.isEmpty()) return true;
        TL_iv.RichText text = inlineText(body);
        if (text == null) return false;
        TL_iv.pageBlockParagraph paragraph = new TL_iv.pageBlockParagraph();
        paragraph.text = text;
        message.blocks.add(paragraph);
        return true;
    }

    boolean setCaption(TLRPC.TL_textWithEntities body) {
        caption = inlineText(body);
        return caption != null;
    }

    boolean addPhoto(TLRPC.Photo photo, boolean spoiler) {
        if (caption == null || photo == null || photo.id == 0 || photo.access_hash == 0 || photo.file_reference == null || photo.file_reference.length == 0) return false;
        TL_iv.pageBlockPhoto block = new TL_iv.pageBlockPhoto();
        block.photo_id = photo.id;
        block.spoiler = spoiler;
        block.caption = pageCaption();
        message.photos.add(photo);
        message.blocks.add(block);
        return true;
    }

    boolean addVideo(TLRPC.Document video, boolean spoiler) {
        if (caption == null || video == null || video.id == 0 || video.access_hash == 0 || video.file_reference == null
                || video.file_reference.length == 0 || videoAttribute(video) == null) return false;
        TL_iv.pageBlockVideo block = new TL_iv.pageBlockVideo();
        block.video_id = video.id;
        block.spoiler = spoiler;
        block.caption = pageCaption();
        message.documents.add(video);
        message.blocks.add(block);
        return true;
    }

    private TL_iv.PageCaption pageCaption() {
        TL_iv.PageCaption result = new TL_iv.PageCaption();
        result.text = caption;
        result.credit = new TL_iv.textEmpty();
        return result;
    }

    static boolean canAttachVisual(MessageObject item) {
        TLRPC.Message m = item.messageOwner;
        if (item.isEphemeral() || item.isSecretMedia() || item.isLivePhoto() || m.ttl != 0 || m.media == null || m.media.ttl_seconds != 0) return false;
        if (item.isPhoto()) return m.media instanceof TLRPC.TL_messageMediaPhoto;
        return m.media instanceof TLRPC.TL_messageMediaDocument && videoAttribute(item.getDocument()) != null;
    }

    static TLRPC.TL_documentAttributeVideo videoAttribute(TLRPC.Document document) {
        if (document == null || !"video/mp4".equalsIgnoreCase(document.mime_type)) return null;
        for (TLRPC.DocumentAttribute attribute : document.attributes) {
            if (attribute instanceof TLRPC.TL_documentAttributeVideo) {
                TLRPC.TL_documentAttributeVideo video = (TLRPC.TL_documentAttributeVideo) attribute;
                if (!video.round_message && video.w > 0 && video.h > 0 && video.duration > 0) return video;
            }
        }
        return null;
    }

    // Use standard entities instead when a rich paragraph/caption cannot represent the original.
    private static TL_iv.RichText inlineText(TLRPC.TL_textWithEntities value) {
        if (value.text.isEmpty()) return new TL_iv.textEmpty();
        if (value.entities.isEmpty()) return plain(value.text);
        ArrayList<TLRPC.MessageEntity> entities = new ArrayList<>(value.entities);
        entities.sort(Comparator.comparingInt(e -> e.offset));
        TL_iv.textConcat result = new TL_iv.textConcat();
        int from = 0;
        for (TLRPC.MessageEntity e : entities) {
            if (e.offset < from || e.length <= 0 || e.offset > value.text.length() - e.length) return null;
            if (splitsSurrogate(value.text, e.offset) || splitsSurrogate(value.text, e.offset + e.length)) return null;
            if (from < e.offset) result.texts.add(plain(value.text.substring(from, e.offset)));
            from = e.offset + e.length;
            String text = value.text.substring(e.offset, from);
            TL_iv.RichText styled;
            if (e instanceof TLRPC.TL_messageEntityBold) styled = new TL_iv.textBold();
            else if (e instanceof TLRPC.TL_messageEntityItalic) styled = new TL_iv.textItalic();
            else if (e instanceof TLRPC.TL_messageEntityUnderline) styled = new TL_iv.textUnderline();
            else if (e instanceof TLRPC.TL_messageEntityStrike) styled = new TL_iv.textStrike();
            else if (e instanceof TLRPC.TL_messageEntityCode) styled = new TL_iv.textFixed();
            else if (e instanceof TLRPC.TL_messageEntitySpoiler) styled = new TL_iv.textSpoiler();
            else if (e instanceof TLRPC.TL_messageEntityTextUrl && e.url != null && !e.url.startsWith(LinkedCustomEmoji.PREFIX)) {
                styled = new TL_iv.textUrl();
                styled.url = e.url;
            } else {
                return null;
            }
            styled.text = plain(text);
            result.texts.add(styled);
        }
        if (from < value.text.length()) result.texts.add(plain(value.text.substring(from)));
        return result.texts.size() == 1 ? result.texts.get(0) : result;
    }

    private static boolean splitsSurrogate(String text, int offset) {
        return offset > 0 && offset < text.length() && Character.isSurrogatePair(text.charAt(offset - 1), text.charAt(offset));
    }

    static ForwardSourceLink tapTarget(TL_iv.RichMessage message, TL_keyboard.KeyboardButtonProto button, String localLabel) {
        if (!(button instanceof TL_iv.textButton) || message == null || message.blocks.isEmpty() || message.blocks.size() > 2) return null;
        if (message.blocks.size() == 2) {
            TL_iv.PageBlock body = message.blocks.get(1);
            if (!(body instanceof TL_iv.pageBlockBlockquote) // Older attributed copies.
                    && !(body instanceof TL_iv.pageBlockParagraph) && !(body instanceof TL_iv.pageBlockPhoto)
                    && !(body instanceof TL_iv.pageBlockVideo)) return null;
        }
        TL_iv.PageBlock block = message.blocks.get(0);
        if (!(block instanceof TL_iv.pageBlockParagraph) || !(block.text instanceof TL_iv.textConcat)) return null;
        ArrayList<TL_iv.RichText> parts = block.text.texts;
        if (parts.size() != 2 || parts.get(1) != button || !(parts.get(0) instanceof TL_iv.textPlain)) return null;
        String label = ((TL_iv.textPlain) parts.get(0)).text;
        if (label == null || !ForwardCopyLayout.isSourceLabel(label.endsWith(" ") ? label.substring(0, label.length() - 1) : label, localLabel)) return null;
        TL_keyboard.InlineButtonType type = ((TL_iv.textButton) button).type;
        return type instanceof TL_keyboard.TL_inlineButtonTypeUrl
                ? ForwardSourceLink.parse(((TL_keyboard.TL_inlineButtonTypeUrl) type).url) : null;
    }

    private static TL_iv.textPlain plain(String text) {
        TL_iv.textPlain node = new TL_iv.textPlain();
        node.text = text;
        return node;
    }
}
