package tw.nekomimi.nekogram.helpers;

import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tgnet.tl.TL_keyboard;

import java.text.Bidi;
import java.util.ArrayList;

/** Rich representation of the same source heading used by an attributed copy. */
final class ForwardRichSource {
    final TL_iv.RichMessage message = new TL_iv.RichMessage();
    final ArrayList<TLRPC.InputUser> users = new ArrayList<>(1);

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

    void addPlainBody(String body) {
        TL_iv.pageBlockParagraph paragraph = new TL_iv.pageBlockParagraph();
        paragraph.text = plain(body);
        message.blocks.add(paragraph);
    }

    static ForwardSourceLink tapTarget(TL_iv.RichMessage message, TL_keyboard.KeyboardButtonProto button, String localLabel) {
        if (!(button instanceof TL_iv.textButton) || message == null || message.blocks.isEmpty() || message.blocks.size() > 2) return null;
        if (message.blocks.size() == 2) {
            TL_iv.PageBlock body = message.blocks.get(1);
            if (!(body instanceof TL_iv.pageBlockBlockquote) // Older attributed copies.
                    && !(body instanceof TL_iv.pageBlockParagraph && body.text instanceof TL_iv.textPlain)) return null;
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
