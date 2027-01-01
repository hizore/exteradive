package app.exteraless.player;

import org.telegram.tlgen.*;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AudioPlayerAlert;

import app.exteraless.appearance.AppearanceConfig;

public final class Md3Player {

    private Md3Player() {
    }

    public static boolean enabled() {
        return AppearanceConfig.md3Player();
    }

    public static boolean miniEnabled() {
        return AppearanceConfig.md3MiniPlayer();
    }

    public static boolean supportsMiniPlayer(MessageObject message) {
        return message != null && message.getId() != 0
                && (message.isMusic() || supportsSpokenMessage(message));
    }

    static boolean supportsSpokenMessage(MessageObject message) {
        return message != null && (message.isVoice() && !message.isVoiceOnce()
                || message.isRoundVideo() && !message.isRoundOnce());
    }

    // A forward belongs to the recorded speaker, even when we forwarded it ourselves.
    // A name-only forward must never acquire the forwarder's photo.
    static long speakerId(MessageObject message) {
        TLRPC.Message owner = message.messageOwner;
        if (owner.fwd_from != null) {
            return DialogObject.getPeerDialogId(owner.fwd_from.from_id);
        }
        long id = DialogObject.getPeerDialogId(owner.from_id);
        if (id != 0) return id;
        if (owner.post) return DialogObject.getPeerDialogId(owner.peer_id);
        if (message.isOut()) return UserConfig.getInstance(message.currentAccount).getClientUserId();
        return DialogObject.isUserDialog(message.getDialogId()) ? message.getDialogId() : 0;
    }

    static String miniTitle(MessageObject message) {
        if (message.isMusic()) return message.getMusicTitle();
        long id = speakerId(message);
        if (id != 0) {
            if (id == UserConfig.getInstance(message.currentAccount).getClientUserId()) return LocaleController.getString(R.string.FromYou);
            TLObject peer = MessagesController.getInstance(message.currentAccount).getUserOrChat(id);
            if (peer instanceof TLGen_User) return UserObject.getUserName((TLGen_User) peer);
            if (peer instanceof TLGen_Chat) return ((TLGen_Chat) peer).title;
        }
        String name = message.messageOwner.fwd_from == null ? null : message.messageOwner.fwd_from.from_name;
        return android.text.TextUtils.isEmpty(name) ? LocaleController.getString(R.string.AudioUnknownArtist) : name;
    }

    static String miniSubtitle(MessageObject message) {
        if (message.isMusic()) return message.getMusicAuthor();
        return LocaleController.getString(message.isRoundVideo() ? R.string.AttachRound : R.string.AttachAudio);
    }

    public static void closePlayer() {
        MediaController mc = MediaController.getInstance();
        if (miniEnabled()) {
            mc.clearMusicPlaylistState();
        }
        mc.cleanupPlayer(true, true);
    }

    private static boolean handles(MessageObject messageObject) {
        return enabled() && messageObject != null && messageObject.isMusic();
    }

    public static BottomSheet create(Context context, Theme.ResourcesProvider resourcesProvider) {
        if (handles(MediaController.getInstance().getPlayingMessageObject())) {
            if (PlayerSheet.instance != null) {
                PlayerSheet.instance.dismissImmediately();
            }
            return new PlayerSheet(context, resourcesProvider);
        }
        return new AudioPlayerAlert(context, resourcesProvider);
    }

    public static void open(BaseFragment fragment, PlayerMiniView source) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        MessageObject messageObject = MediaController.getInstance().getPlayingMessageObject();
        if (!supportsMiniPlayer(messageObject)) {
            return;
        }
        Dialog hostDialog = fragment.getVisibleDialog();
        boolean inDialog = source != null && hostDialog != null && hostDialog.getWindow() != null
                && source.getRootView() == hostDialog.getWindow().getDecorView();
        if (supportsSpokenMessage(messageObject)) {
            if (inDialog) fragment.dismissCurrentDialog();
            PlayerActions.showInChat(fragment, messageObject);
            return;
        }
        BottomSheet sheet = create(fragment.getParentActivity(), fragment.getResourceProvider());
        if (sheet instanceof PlayerSheet) {
            ((PlayerSheet) sheet).setTransitionSource(source);
        } else if (sheet instanceof AudioPlayerAlert) {
            ((AudioPlayerAlert) sheet).setTransitionSource(source);
        }
        // Keep an attachment picker's card and its audio preview alive underneath the player.
        if (inDialog) sheet.show();
        else fragment.showDialog(sheet);
    }

    public static boolean hidesContextPlayer(BaseFragment fragment, MessageObject messageObject) {
        if (!miniEnabled() || fragment == null || !supportsMiniPlayer(messageObject)) {
            return false;
        }
        Bundle args = fragment.getArguments();
        return args != null && args.getBoolean("hasMainTabs", false);
    }
}
