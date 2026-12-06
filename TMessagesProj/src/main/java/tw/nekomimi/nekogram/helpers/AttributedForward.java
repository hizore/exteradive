package tw.nekomimi.nekogram.helpers;

import android.text.TextUtils;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessageSuggestionParams;
import org.telegram.messenger.SendMessageChatArguments;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.iv.RichMediaUploader;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import tw.nekomimi.nekogram.helpers.ForwardCopyLayout.Part;

/** Sends an attributed copy using Telegram messages, captions, and rich source buttons. */
public final class AttributedForward {
    private final AccountInstance account;
    private final long dialogId, payStars, monoForumPeer;
    private final MessageObject thread;
    private final boolean notify;
    private final int scheduleDate, mode, shortcutId;
    private final String shortcut;
    private final MessageSuggestionParams suggestion;
    private final ArrayDeque<Part> pending;
    private final HashMap<MessageObject, String> paths = new HashMap<>();
    private final Runnable after, onMediaError;

    private AttributedForward(AccountInstance account, ArrayList<Part> parts, long dialogId, MessageObject thread,
                              boolean notify, int scheduleDate, int mode, String shortcut, int shortcutId,
                              long payStars, long monoForumPeer, MessageSuggestionParams suggestion, Runnable after, Runnable onMediaError) {
        this.account = account;
        this.dialogId = dialogId;
        this.thread = thread;
        this.notify = notify;
        this.scheduleDate = scheduleDate;
        this.mode = mode;
        this.shortcut = shortcut;
        this.shortcutId = shortcutId;
        this.payStars = payStars;
        this.monoForumPeer = monoForumPeer;
        this.suggestion = suggestion;
        this.after = after;
        this.onMediaError = onMediaError;
        pending = new ArrayDeque<>(parts);
    }

    public static int messageCount(AccountInstance account, List<MessageObject> selected, long target) {
        int count = 0;
        for (Part part : ForwardCopyLayout.plan(account, selected, target)) count += part.messageCount();
        return count;
    }

    public static boolean send(AccountInstance account, ArrayList<MessageObject> messages, long dialogId, MessageObject thread,
                               boolean notify, int scheduleDate, int mode, String shortcut, int shortcutId,
                               long payStars, long monoForumPeer, MessageSuggestionParams suggestion, Runnable after, Runnable onMediaError) {
        if (!account.getMessageHelper().canSendMessagesAsCopy(messages)) return false;
        ArrayList<Part> parts = ForwardCopyLayout.plan(account, messages, dialogId);
        AttributedForward batch = new AttributedForward(account, parts, dialogId, thread, notify, scheduleDate, mode,
                shortcut, shortcutId, payStars, monoForumPeer, suggestion, after, onMediaError);
        // Check every attachment before sending the first part of the batch.
        for (Part part : parts) {
            switch (part.kind) {
                case DOCUMENT: case VISUAL: case ROUND:
                    for (MessageObject item : part.items) {
                        String path = MessageHelper.getPathToMessage(item, account.getCurrentAccount());
                        if (TextUtils.isEmpty(path)) return false;
                        batch.paths.put(item, path);
                    }
                    break;
            }
        }
        batch.sendNext();
        return true;
    }

    private void sendNext() {
        if (pending.isEmpty()) {
            if (after != null) after.run();
            return;
        }
        Part part = pending.removeFirst();
        SendMessageChatArguments.Builder args = new SendMessageChatArguments.Builder();
        args.setPreserveTextSpacing(true);
        args.setQuickReplyShortcut(shortcut, shortcutId);
        if (!pending.isEmpty() || after != null) {
            int[] remaining = { part.messageCount() };
            args.setAfterOrderedSend(() -> {
                if (--remaining[0] == 0) AndroidUtilities.runOnUIThread(this::sendNext);
            });
        }
        submit(part, args.build());
    }

    private void submit(Part part, SendMessageChatArguments args) {
        MessageObject first = part.items.isEmpty() ? null : part.items.get(0);
        if (part.richSource != null) {
            if (part.kind == ForwardCopyLayout.Kind.VISUAL) uploadRichVisual(part, first, args);
            else sendRich(part.richSource, args);
            return;
        }
        String text = part.content.text;
        ArrayList<TLRPC.MessageEntity> entities = part.content.entities;
        switch (part.kind) {
            case TEXT: case WEB_PREVIEW:
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(text, dialogId, thread, thread, null, false, entities, null, null, notify, scheduleDate, 0, null, false);
                if (part.kind == ForwardCopyLayout.Kind.WEB_PREVIEW) {
                    params.mediaWebPage = (TLRPC.TL_messageMediaWebPage) MessageObject.getMedia(first.messageOwner);
                    params.invert_media = part.captionAbove;
                }
                sendMessage(params, args);
                break;
            case VISUAL:
                sendVisual(part, args);
                break;
            case DOCUMENT:
                ArrayList<String> files = new ArrayList<>();
                for (MessageObject item : part.items) files.add(paths.get(item));
                String mime = files.size() == 1 ? first.getDocument().mime_type : null;
                SendMessagesHelper.prepareSendingDocuments(account, files, files, null, text, entities, mime, dialogId, thread, thread, null, null, null, notify, scheduleDate, 0, null, args, 0, false, payStars, monoForumPeer, suggestion);
                break;
            case ROUND:
                VideoEditedInfo info = first.videoEditedInfo != null ? first.videoEditedInfo : new VideoEditedInfo();
                info.roundVideo = true;
                SendMessagesHelper.prepareSendingVideo(account, paths.get(first), info, null, null, dialogId, thread, thread, null, null, null, first.messageOwner.ttl, null, notify, scheduleDate, 0, false, first.hasMediaSpoilers(), null, args, 0, payStars, monoForumPeer, suggestion);
                break;
            case STICKER:
                account.getSendMessagesHelper().sendSticker(first.getDocument(), null, dialogId, thread, thread, null, null, null, notify, scheduleDate, 0, false, null, args, payStars, monoForumPeer, suggestion);
                break;
        }
    }

    private void uploadRichVisual(Part part, MessageObject item, SendMessageChatArguments args) {
        boolean spoiler = item.hasMediaSpoilers();
        boolean isVideo = item.isVideo();
        TLRPC.TL_documentAttributeVideo video = isVideo ? ForwardRichSource.videoAttribute(item.getDocument()) : null;
        if (isVideo && video == null) {
            sendVisualBackup(part, args);
            return;
        }
        // Upload the local copy, just as for a regular copied video. Don't reuse its original file reference.
        new RichMediaUploader(account.getCurrentAccount(), paths.get(item), isVideo,
                video != null ? video.w : 0, video != null ? video.h : 0, video != null ? (int) Math.ceil(video.duration) : 0,
                new RichMediaUploader.Listener() {
                    @Override public void onPhotoUploaded(TLRPC.Photo photo) {
                        if (part.richSource.addPhoto(photo, spoiler)) sendRich(part.richSource, args);
                        else onError();
                    }

                    @Override public void onVideoUploaded(TLRPC.Document video) {
                        if (part.richSource.addVideo(video, spoiler)) sendRich(part.richSource, args);
                        else onError();
                    }

                    @Override public void onError() {
                        sendVisualBackup(part, args);
                    }
                }).start();
    }

    private void sendVisualBackup(Part part, SendMessageChatArguments args) {
        if (part.content != null) sendVisual(part, args);
        else if (onMediaError != null) onMediaError.run();
    }

    private void sendVisual(Part part, SendMessageChatArguments args) {
        ArrayList<SendMessagesHelper.SendingMediaInfo> media = new ArrayList<>();
        for (MessageObject item : part.items) {
            boolean captionHere = media.isEmpty();
            media.add(MessageHelper.createSendingMediaInfo(item, paths.get(item), captionHere ? part.content.text : null,
                    captionHere ? part.content.entities : null));
        }
        SendMessagesHelper.prepareSendingMedia(account, media, dialogId, thread, thread, null, null, false, media.size() > 1, null, notify, scheduleDate, 0, mode, false, null, args, 0, part.captionAbove, payStars, monoForumPeer, suggestion);
    }

    private void sendRich(ForwardRichSource richSource, SendMessageChatArguments args) {
        SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.ofRichMessage(richSource.message, dialogId, thread, thread, null, null, notify, scheduleDate, 0);
        params.richMessageInputUsers = richSource.users;
        sendMessage(params, args);
    }

    private void sendMessage(SendMessagesHelper.SendMessageParams params, SendMessageChatArguments args) {
        params.sendMessageChatArguments = args;
        params.payStars = payStars;
        params.monoForumPeer = monoForumPeer;
        params.suggestionParams = suggestion;
        account.getSendMessagesHelper().sendMessage(params);
    }
}
