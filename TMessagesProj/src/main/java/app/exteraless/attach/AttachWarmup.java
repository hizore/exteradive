package app.exteraless.attach;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.drawable.BitmapDrawable;
import android.os.CancellationSignal;
import android.os.Looper;
import android.os.MessageQueue;
import android.os.PowerManager;
import android.os.Process;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.GalleryPhotoPool;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MediaController;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.ChatAttachAlertPhotoLayout;
import org.telegram.utils.gallery.GalleryAlbum;
import org.telegram.utils.gallery.GallerySnapshot;
import org.telegram.utils.gallery.GalleryStore;

import java.util.ArrayList;

/** Owned by one chat. View state and the shared bitmap LRU are touched only on the UI thread. */
public final class AttachWarmup {
    private static final int DELAY_MS = 400;
    private static DispatchQueue worker;

    private final ChatActivity chat;
    private final Runnable enqueueIdle = this::enqueueIdle;
    private final MessageQueue.IdleHandler idle = this::onIdle;
    private boolean scheduled, idleQueued, opening, pressed, waitingForGallery;
    private final GalleryStore.Listener galleryListener = (previous, current, prepared, guids) -> {
        stopWaitingForGallery();
        if (!opening && canContinue()) warm(current.allMedia);
    };
    private CancellationSignal session;
    private ArrayList<MediaController.PhotoEntry> thumbs;
    private int nextThumb, thumbPx, budget;

    public AttachWarmup(ChatActivity chat) {
        this.chat = chat;
    }

    private static DispatchQueue worker() {
        if (worker == null) worker = new DispatchQueue("AttachRecentMedia", true, Process.THREAD_PRIORITY_BACKGROUND);
        return worker;
    }

    public void schedule() {
        if (session != null || scheduled || idleQueued) return;
        scheduled = true;
        AndroidUtilities.runOnUIThread(enqueueIdle, DELAY_MS);
    }

    private void enqueueIdle() {
        scheduled = false;
        idleQueued = true;
        Looper.myQueue().addIdleHandler(idle);
    }

    private boolean onIdle() {
        idleQueued = false;
        if (chat.canPrepareAttachPicker() && chat.isAttachPickerIdle() && eligible()) start();
        return false;
    }

    private boolean eligible() {
        Context context = chat.getParentActivity();
        if (!MediaController.hasGalleryAccess(context) || LiteMode.isPowerSaverApplied()
                || !LiteMode.isEnabled(LiteMode.FLAGS_CHAT) || !LiteMode.isEnabled(LiteMode.FLAG_AUTOPLAY_VIDEOS)) return false;
        ActivityManager memory = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return memory != null && !memory.isLowRamDevice() && power != null && !power.isPowerSaveMode();
    }

    private void clearDelay() {
        if (scheduled) AndroidUtilities.cancelRunOnUIThread(enqueueIdle);
        if (idleQueued) Looper.myQueue().removeIdleHandler(idle);
        scheduled = idleQueued = false;
    }

    public void onDown() {
        clearDelay();
        if (!chat.canPrepareAttachPicker() || !eligible()) {
            if (!opening) cancel();
            return;
        }
        pressed = true;
        if (session == null) {
            start();
        } else if (!waitingForGallery && thumbs == null) {
            // An idle chat can outlive the cache entries. Fill any misses again on touch down.
            final GallerySnapshot snapshot = GalleryStore.getInstance().snapshot();
            if (snapshot != null) warm(snapshot.allMedia);
        }
    }

    /** A real open loads the gallery even on low-RAM phones where speculative work is disabled. */
    public void onOpen() {
        clearDelay();
        if (!MediaController.hasGalleryAccess(chat.getParentActivity())) {
            cancel();
            return;
        }
        opening = pressed = true;
        stopWaitingForGallery();
        GalleryStore.getInstance().load(0);
    }

    private void start() {
        final CancellationSignal token = session = new CancellationSignal();
        final GalleryStore store = GalleryStore.getInstance();
        final GallerySnapshot snapshot = store.snapshot();
        if (snapshot == null) {
            waitingForGallery = true;
            store.addListener(galleryListener);
            store.load(0);
        }
        // Never call init() here: it clears existing selections, captions, and camera captures.
        chat.prepareAttachPicker();
        if (chat.chatAttachAlert != null) chat.chatAttachAlert.getPhotoLayout().prepareCameraPlaceholder(token);
        if (snapshot != null) warm(snapshot.allMedia);
    }

    private boolean canContinue() {
        if (chat.chatAttachAlert != null && !chat.isPaused() && chat.isLastFragment() && chat.canSendAttachMedia()
                && (opening ? chat.chatAttachAlert.isShowing() && !chat.chatAttachAlert.isDismissed()
                    && MediaController.hasGalleryAccess(chat.getParentActivity()) : chat.canPrepareAttachPicker() && eligible())) return true;
        cancel();
        return false;
    }

    private void stopWaitingForGallery() {
        if (waitingForGallery) {
            waitingForGallery = false;
            GalleryStore.getInstance().removeListener(galleryListener);
        }
    }

    private void warm(GalleryAlbum album) {
        if (album == null || album.items.length == 0) return;
        int count = Math.min(album.items.length, ChatAttachAlertPhotoLayout.gridColumns() * 8);
        budget = ImageLoader.getInstance().galleryWarmupBudget();
        thumbPx = Math.min(ChatAttachAlertPhotoLayout.gridItemSize(chat.getFragmentView().getWidth()), (int) Math.sqrt(budget / (4 * count)));
        if (thumbPx < AndroidUtilities.dp(48)) return;
        thumbs = new ArrayList<>(count);
        GalleryPhotoPool pool = new GalleryPhotoPool();
        for (int i = 0; i < count; i++) thumbs.add(pool.get(album.items[i]));
        nextThumb = 0;
        warmNext();
    }

    // At most one unowned bitmap in flight. Recheck free LRU space at insertion, when a
    // scrolling chat or a visible receiver may already have filled the cache or decoded this key.
    private void warmNext() {
        ImageLoader loader = ImageLoader.getInstance();
        final CancellationSignal token = session;
        while (thumbs != null && nextThumb < thumbs.size() && budget > 0) {
            MediaController.PhotoEntry entry = thumbs.get(nextThumb++);
            if (entry.coverPath != null || entry.thumbPath != null || entry.imageId <= 0) continue;
            ImageLocation location = ImageLocation.getForGalleryThumb(entry, thumbPx);
            if (location == null) continue;
            String key = location.getKey(null, null, false);
            if (loader.getFromMemCache(key) != null) continue;
            Runnable decode = () -> {
                BitmapDrawable image = ImageLoader.decodeGalleryThumb(location, token);
                AndroidUtilities.runOnUIThread(() -> {
                    boolean active = session == token && canContinue();
                    if (image != null) {
                        int bytes = image.getBitmap().getByteCount();
                        if (active && bytes <= budget && loader.cacheGalleryThumb(key, image)) budget -= bytes;
                        else image.getBitmap().recycle();
                    }
                    if (active) warmNext();
                });
            };
            if (pressed) worker().postToFrontRunnable(decode);
            else worker().postRunnable(decode);
            return;
        }
        thumbs = null;
    }

    public void cancel() {
        clearDelay();
        if (session != null) session.cancel();
        stopWaitingForGallery();
        session = null;
        opening = pressed = false;
        thumbs = null;
    }
}
