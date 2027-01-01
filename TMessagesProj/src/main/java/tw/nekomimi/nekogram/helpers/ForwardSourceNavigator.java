package tw.nekomimi.nekogram.helpers;

import org.telegram.tlgen.*;

import android.os.Bundle;
import android.text.style.CharacterStyle;
import android.text.style.URLSpan;

import androidx.collection.LongSparseArray;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.R;
import org.telegram.messenger.TopicsController;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.browser.Browser;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tgnet.tl.TL_keyboard;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.Forum.ForumUtilities;

/** A single tap. Resolve access with the receiving account before putting a chat on the stack. */
public final class ForwardSourceNavigator {
    private final ChatActivity fragment;
    private final ForwardSourceLink link;
    private final MessagesController controller;
    private final MessagesStorage storage;
    private Browser.Progress progress;
    private final long self;
    private final int fromId;
    private final long copySender;
    private int requestId;
    private boolean done, broadcast;

    public static ForwardSourceNavigator forTap(ChatActivity fragment, MessageObject message, CharSequence caption, CharacterStyle span) {
        if (!(span instanceof URLSpan)) return null;
        ForwardSourceLink link = message == null ? null : ForwardSourcePill.target(message.messageText, span);
        if (link == null) link = ForwardSourcePill.target(caption, span);
        return link == null ? null : new ForwardSourceNavigator(fragment, link, message);
    }

    public static ForwardSourceNavigator forRichButton(ChatActivity fragment, MessageObject message, TL_keyboard.KeyboardButtonProto button) {
        if (message == null || message.messageOwner == null || message.messageOwner.rich_message == null) return null;
        ForwardSourceLink link = ForwardRichSource.tapTarget(message.messageOwner.rich_message, button,
                LocaleController.getString(R.string.ForwardCopyFrom));
        return link == null ? null : new ForwardSourceNavigator(fragment, link, message);
    }

    private ForwardSourceNavigator(ChatActivity fragment, ForwardSourceLink link, MessageObject copy) {
        this.fragment = fragment;
        this.link = link;
        fromId = copy == null ? 0 : copy.getId();
        copySender = copy == null ? 0 : ForwardCopyLayout.sourceId(copy.messageOwner, fragment.getUserConfig().getClientUserId());
        controller = fragment.getMessagesController();
        storage = fragment.getMessagesStorage();
        self = fragment.getUserConfig().getClientUserId();
    }

    public void open(Browser.Progress progress) {
        this.progress = progress;
        if (progress != null) {
            progress.onCancel(() -> {
                done = true;
                if (requestId != 0) fragment.getConnectionsManager().cancelRequest(requestId, true);
            });
            progress.init();
        }
        if (link.messageId == 0) {
            openAuthor();
        } else if (link.isPost()) {
            cachedPeer(-link.chatId, peer -> {
                TLGen_Chat known = peer instanceof TLGen_Chat ? (TLGen_Chat) peer : null;
                broadcast = ChatObject.isChannelAndNotMegaGroup(known);
                if (ChatObject.isChannel(known) && !known.min && !inaccessible(known)) {
                    getPost(known);
                } else if (link.chatUsername != null) {
                    resolveName(link.chatUsername, did -> {
                        if (did < 0 && (link.chatId == 0 || -did == link.chatId)) getPost(controller.getChat(-did));
                        else getChannelById(known);
                    });
                } else {
                    getChannelById(known);
                }
            });
        } else if (link.isOwner(self)) {
            TLMethod_messages_getMessages req = new TLMethod_messages_getMessages();
            req.id.add(org.telegram.messenger.utils.tlutils.TLInputMessageHelper.of(link.messageId));
            messages(req, res -> {
                for (TLRPC.Message m : res.messages) {
                    if (link.isOwnersMessage(m)) { openMessage(m); return; }
                }
                if (link.chatId > 0) missingGroupMessage(link.chatId, res); else error(R.string.MessageNotFound);
            });
        } else if (link.privatePeerTag == null) {
            history(-link.chatId);
        } else if (!link.isPrivatePeer(self)) {
            unavailable();
        } else if (link.isOwner(copySender)) {
            history(copySender);
        } else if (link.isOwner(link.authorId)) {
            history(link.authorId);
        } else {
            // E.g. the other participant posted the copy under a channel's name. Resolve the
            // existing PM locally without publishing either party's private dialog list or ID.
            storage.getStorageQueue().postRunnable(() -> {
                long owner = 0;
                SQLiteCursor cursor = null;
                try {
                    cursor = storage.getDatabase().queryFinalized("SELECT did FROM dialogs WHERE did > 0");
                    while (cursor.next()) {
                        long did = cursor.longValue(0);
                        if (DialogObject.isUserDialog(did) && link.isOwner(did)) { owner = did; break; }
                    }
                } catch (Exception e) { FileLog.e(e); } finally { if (cursor != null) cursor.dispose(); }
                final long dialog = owner;
                AndroidUtilities.runOnUIThread(() -> { if (active()) history(dialog); });
            });
        }
    }

    private void history(long dialog) {
        if (dialog == 0) { unavailable(); return; }
        cachedPeer(dialog, peer -> {
            TLMethod_messages_getHistory req = new TLMethod_messages_getHistory();
            req.peer = dialog > 0 ? controller.getInputPeer(dialog) : new TLGen_InputPeer_inputPeerChat();
            if (dialog < 0) req.peer.chat_id = -dialog;
            req.offset_date = link.date == Integer.MAX_VALUE ? link.date : link.date + 1;
            req.limit = 100;
            messages(req, res -> {
                TLRPC.Message m = link.findInHistory(res.messages, self, dialog, req.limit);
                if (m != null) openMessage(m);
                else if (dialog < 0) missingGroupMessage(-dialog, res);
                else error(R.string.MessageNotFound);
            });
        });
    }

    private void missingGroupMessage(long chatId, TLGen_messages_Messages result) {
        for (TLGen_Chat chat : result.chats) {
            if (chat.id == chatId) {
                if (inaccessible(chat)) unavailable(); else error(R.string.MessageNotFound);
                return;
            }
        }
        // Empty histories may omit chats. A stale local membership must not turn a deleted
        // message into a profile redirect (or conceal the fallback after leaving a group).
        TLMethod_messages_getChats req = new TLMethod_messages_getChats();
        req.id.add(chatId);
        request(req, response -> {
            if (response instanceof TLGen_messages_Chats) {
                for (TLGen_Chat chat : ((TLGen_messages_Chats) response).chats) {
                    if (chat.id == chatId && !inaccessible(chat)) { error(R.string.MessageNotFound); return; }
                }
            }
            unavailable();
        });
    }

    private void getChannelById(TLGen_Chat known) {
        if (link.chatId == 0) { unavailable(); return; }
        TLMethod_channels_getChannels req = new TLMethod_channels_getChannels();
        req.id.add(inputChannel(link.chatId, known));
        request(req, res -> {
            if (res instanceof TLGen_messages_Chats) {
                for (TLGen_Chat chat : ((TLGen_messages_Chats) res).chats) {
                    if (chat.id != link.chatId) continue;
                    controller.putChat(chat, false);
                    getPost(chat);
                    return;
                }
            }
            unavailable();
        });
    }

    private TLGen_InputChannel inputChannel(long id, TLGen_Chat known) {
        if (known != null && known.access_hash == 0 && known.fromMessageId != 0 && known.fromMessageDialogId != 0) {
            TLGen_InputChannel_inputChannelFromMessage entry = new TLGen_InputChannel_inputChannelFromMessage();
            entry.channel_id = id;
            entry.peer = controller.getInputPeer(known.fromMessageDialogId);
            entry.msg_id = known.fromMessageId;
            return entry;
        }
        TLGen_InputChannel_inputChannel entry = new TLGen_InputChannel_inputChannel();
        entry.channel_id = id;
        entry.access_hash = known == null ? 0 : known.access_hash;
        return entry;
    }

    private void getPost(TLGen_Chat chat) {
        if (chat != null) broadcast = ChatObject.isChannelAndNotMegaGroup(chat);
        if (!ChatObject.isChannel(chat) || inaccessible(chat)) { unavailable(); return; }
        TLMethod_channels_getMessages req = new TLMethod_channels_getMessages();
        req.channel = inputChannel(chat.id, chat);
        req.id.add(org.telegram.messenger.utils.tlutils.TLInputMessageHelper.of(link.messageId));
        messages(req, res -> {
            for (TLRPC.Message m : res.messages) {
                if (ForwardSourceLink.isMessage(m) && m.peer_id.channel_id == chat.id && m.id == link.messageId) {
                    openMessage(m);
                    return;
                }
            }
            if (inaccessible(controller.getChat(chat.id))) unavailable(); else error(R.string.MessageNotFound);
        });
    }

    private boolean inaccessible(TLGen_Chat chat) {
        return chat == null || ChatObject.isKickedFromChat(chat) || chat.left && !ChatObject.isPublic(chat)
                || controller.getRestrictionReason(chat.restriction_reason) != null;
    }

    private void messages(org.telegram.tgnet.TLMethod<?> req, Utilities.Callback<TLGen_messages_Messages> callback) {
        request(req, response -> {
            if (!(response instanceof TLGen_messages_Messages)) { unavailable(); return; }
            TLGen_messages_Messages res = (TLGen_messages_Messages) response;
            controller.putUsers(res.users, false);
            controller.putChats(res.chats, false);
            storage.putUsersAndChats(res.users, res.chats, true, true);
            callback.run(res);
        });
    }

    private void openMessage(TLRPC.Message message) {
        long did = MessageObject.getDialogId(message);
        TLGen_Chat chat = did < 0 ? controller.getChat(-did) : null;
        if (did < 0 && inaccessible(chat)) { unavailable(); return; }
        Bundle args = new Bundle();
        args.putLong(did < 0 ? "chat_id" : "user_id", Math.abs(did));
        args.putInt("message_id", message.id);
        args.putBoolean("need_remove_previous_same_chat_activity", false);
        if (!controller.checkCanOpenChat(args, fragment)) { finish(); return; }
        boolean forum = ChatObject.isForum(chat);
        long topic = forum ? MessageObject.getTopicId(fragment.getCurrentAccount(), message, true) : 0;
        if (fragment.getChatMode() == 0 && fragment.getDialogId() == did
                && (forum ? fragment.getTopicId() == topic : !fragment.isThreadChat())) {
            finish();
            fragment.scrollToMessageId(message.id, fromId, true, 0, true, 0);
            return;
        }
        if (forum) {
            TopicsController topics = controller.getTopicsController();
            TLRPC.TL_forumTopic cached = topics.findTopic(-did, topic);
            if (cached != null && cached.topicStartMessage != null) {
                present(ForumUtilities.getChatActivityForTopic(fragment, -did, cached, message.id, args));
            } else {
                TLMethod_messages_getForumTopicsByID req = new TLMethod_messages_getForumTopicsByID();
                req.peer = controller.getInputPeer(did);
                req.topics.add((int) topic);
                request(req, response -> {
                    if (!(response instanceof TLGen_messages_ForumTopics)) { unavailable(); return; }
                    TLGen_messages_ForumTopics res = (TLGen_messages_ForumTopics) response;
                    controller.putUsers(res.users, false);
                    controller.putChats(res.chats, false);
                    LongSparseArray<TLRPC.Message> byId = new LongSparseArray<>();
                    for (TLRPC.Message m : res.messages) byId.put(m.id, m);
                    topics.processTopics(-did, res.topics, byId, false, TopicsController.LOAD_TYPE_LOAD_UNKNOWN, -1);
                    present(ForumUtilities.getChatActivityForTopic(fragment, -did, topics.findTopic(-did, topic), message.id, args));
                });
            }
        } else {
            ChatActivity target = new ChatActivity(args);
            target.setHighlightMessageId(message.id);
            present(target);
        }
    }

    private void unavailable() {
        if (!broadcast && link.authorId > 0) openAuthor(); else error(R.string.LinkNotFound);
    }

    private void openAuthor() {
        cachedPeer(link.authorId, peer -> {
            if (peer instanceof TLGen_User && !((TLGen_User) peer).min) { openUserChat((TLGen_User) peer); return; }
            if (link.authorUsername != null) {
                resolveName(link.authorUsername, did -> {
                    if (did > 0 && (link.authorId == 0 || link.authorId == did)) openUserChat(controller.getUser(did));
                    else getUserById(); // The username may have changed hands.
                });
            } else getUserById();
        });
    }

    private void getUserById() {
        if (link.authorId == 0) { error(R.string.NoUsernameFound2); return; }
        TLMethod_users_getUsers req = new TLMethod_users_getUsers();
        TLGen_User known = controller.getUser(link.authorId);
        TLGen_InputUser input = known != null ? controller.getInputUser(known) : new TLGen_InputUser_inputUser();
        input.user_id = link.authorId;
        req.id.add(input);
        request(req, res -> {
            if (res instanceof Vector) {
                for (Object item : ((Vector<?>) res).objects) {
                    if (item instanceof TLGen_User && ((TLGen_User) item).id == link.authorId) {
                        TLGen_User user = (TLGen_User) item;
                        controller.putUser(user, false);
                        openUserChat(user);
                        return;
                    }
                }
            }
            error(R.string.NoUsernameFound2);
        });
    }

    private void openUserChat(TLGen_User user) {
        if (user == null || UserObject.isDeleted(user)) { error(R.string.NoUsernameFound2); return; }
        if (fragment.getDialogId() == user.id && fragment.getChatMode() == ChatActivity.MODE_DEFAULT && !fragment.isThreadChat()) {
            finish();
            return;
        }
        Bundle args = new Bundle();
        args.putLong("user_id", user.id);
        if (controller.checkCanOpenChat(args, fragment)) present(new ChatActivity(args)); else finish();
    }

    private void present(BaseFragment target) {
        if (target == null) { error(R.string.MessageNotFound); return; }
        target.setCurrentAccount(fragment.getCurrentAccount());
        finish();
        if (!fragment.presentFragment(target)) bulletin(R.string.LinkNotFound);
    }

    private void cachedPeer(long did, Utilities.Callback<TLObject> callback) {
        TLObject memory = controller.getUserOrChat(did);
        if (did == 0 || memory != null) { callback.run(memory); return; }
        storage.getStorageQueue().postRunnable(() -> {
            TLObject peer = did > 0 ? storage.getUser(did) : storage.getChat(-did);
            AndroidUtilities.runOnUIThread(() -> {
                if (!active()) return;
                if (peer instanceof TLGen_Chat) controller.putChat((TLGen_Chat) peer, true);
                if (peer instanceof TLGen_User) controller.putUser((TLGen_User) peer, true);
                callback.run(controller.getUserOrChat(did));
            });
        });
    }

    private void resolveName(String name, Utilities.Callback<Long> callback) {
        TLMethod_contacts_resolveUsername req = new TLMethod_contacts_resolveUsername();
        req.username = name;
        request(req, response -> {
            if (!(response instanceof TLGen_contacts_ResolvedPeer)) { callback.run(0L); return; }
            TLGen_contacts_ResolvedPeer res = (TLGen_contacts_ResolvedPeer) response;
            controller.putUsers(res.users, false);
            controller.putChats(res.chats, false);
            storage.putUsersAndChats(res.users, res.chats, true, true);
            callback.run(MessageObject.getPeerId(res.peer));
        });
    }

    private void request(org.telegram.tgnet.TLMethod<?> req, Utilities.Callback<TLObject> callback) {
        ConnectionsManager cm = fragment.getConnectionsManager();
        requestId = cm.sendRequest(req, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
            requestId = 0;
            if (!active()) return;
            if (err != null && (req instanceof TLMethod_messages_getMessages || req instanceof TLMethod_channels_getMessages)
                    && ("MESSAGE_ID_INVALID".equals(err.text) || "MSG_ID_INVALID".equals(err.text))) {
                error(R.string.MessageNotFound);
            } else if (err != null && err.code != 400 && err.code != 403) {
                error(err.code == 420 || err.code == 429 ? R.string.FloodWait : R.string.ErrorOccurred);
            } else callback.run(err == null ? res : null);
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
        cm.bindRequestToGuid(requestId, fragment.getClassGuid());
    }

    private boolean active() {
        if (done) return false;
        if (fragment.isFinished || fragment.isRemovingFromStack() || fragment.isPaused() || fragment.getParentActivity() == null) {
            finish();
            return false;
        }
        return true;
    }

    private void finish() {
        done = true;
        if (progress != null) { progress.onCancel(null); progress.end(); }
    }

    private void error(int text) { finish(); bulletin(text); }

    private void bulletin(int text) { BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(text)).show(); }
}
