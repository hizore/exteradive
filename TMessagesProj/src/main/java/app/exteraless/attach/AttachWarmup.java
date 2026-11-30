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
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MediaController;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.ChatAttachAlertPhotoLayout;

import java.util.ArrayList;

/** Owned by one chat. View state and the shared bitmap LRU are touched only on the UI thread. */
public final class AttachWarmup {
    private static final int DELAY_MS = 400;
    private static DispatchQueue worker;

    private final ChatActivity chat;
    private final Runnable enqueueIdle = this::enqueueIdle;
    private final MessageQueue.IdleHandler idle = this::onIdle;
    private boolean scheduled, idleQueued, opening, pressed, initialQuery;
    private CancellationSignal session, albumScan, refresh;
    private MediaController.RecentGallery firstPage;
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
        if (chat.canPrepareAttachPicker() && chat.isAttachPickerIdle() && eligible()) start(false);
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
            start(false);
        } else if (!initialQuery && thumbs == null) {
            // An idle chat can outlive the cache entries. Fill any misses again on touch down.
            MediaController.AlbumEntry album = MediaController.allMediaAlbumEntry;
            if (album == null && firstPage != null) album = firstPage.album;
            if (album != null) warm(album);
        }
    }

    /** A real open can still use the bounded query on a low-RAM phone, without any speculation. */
    public void onOpen() {
        clearDelay();
        if (!MediaController.hasGalleryAccess(chat.getParentActivity())) {
            cancel();
            return;
        }
        opening = pressed = true;
        if (session == null) start(true);
        if (!initialQuery) {
            MediaController.ensureGalleryPhotosAlbumsLoaded();
            refresh();
        }
    }

    private void start(boolean onDemand) {
        final CancellationSignal token = session = new CancellationSignal();
        // Start storage I/O before constructing the sheet. Never run init() here: it clears
        // camera captures, selected photo edits and the caption, and needs current chat restrictions.
        if (MediaController.getGalleryWatermark() == null) {
            initialQuery = true;
            worker().postToFrontRunnable(() -> {
                MediaController.RecentGallery result = MediaController.queryRecentGallery(null, token);
                AndroidUtilities.runOnUIThread(() -> {
                    if (token != session) return;
                    initialQuery = false;
                    if (!canContinue()) return;
                    firstPage = result;
                    if (result != null) {
                        chat.chatAttachAlert.getPhotoLayout().setRecentGallery(result);
                        if (!onDemand) warm(result.album);
                    }
                    if (opening && (result != null || MediaController.getGalleryWatermark() != null)) refresh();
                    // Each concurrent ContentResolver query needs its own cancellation signal.
                    if (opening) MediaController.ensureGalleryPhotosAlbumsLoaded();
                    else MediaController.preloadGalleryPhotosAlbums(albumScan = new CancellationSignal());
                });
            });
        } else if (!onDemand && MediaController.allMediaAlbumEntry != null) {
            warm(MediaController.allMediaAlbumEntry);
        }
        if (!onDemand) {
            chat.prepareAttachPicker();
            if (chat.chatAttachAlert != null) chat.chatAttachAlert.getPhotoLayout().prepareCameraPlaceholder(token);
        }
    }

    private boolean canContinue() {
        if (chat.chatAttachAlert != null && !chat.isPaused() && chat.isLastFragment() && chat.canSendAttachMedia()
                && (opening ? chat.chatAttachAlert.isShowing() && !chat.chatAttachAlert.isDismissed()
                    && MediaController.hasGalleryAccess(chat.getParentActivity()) : chat.canPrepareAttachPicker() && eligible())) return true;
        cancel();
        return false;
    }

    private void refresh() {
        MediaController.GalleryWatermark full = MediaController.getGalleryWatermark();
        // If a full scan exists, query relative to it. A newer bounded page is not an inventory
        // of all rows inserted since that scan, especially for imports with old modification dates.
        MediaController.GalleryWatermark after = full != null ? full : firstPage == null ? null : firstPage.watermark;
        if (refresh != null) refresh.cancel();
        final CancellationSignal query = refresh = new CancellationSignal();
        worker().postToFrontRunnable(() -> {
            MediaController.RecentGallery fresh = MediaController.queryRecentGallery(after, query);
            AndroidUtilities.runOnUIThread(() -> {
                if (refresh != query || !canContinue()) return;
                refresh = null;
                if (fresh == null) {
                    MediaController.loadGalleryPhotosAlbums(0);
                } else {
                    chat.chatAttachAlert.getPhotoLayout().setFreshGallery(fresh);
                }
            });
        });
    }

    private void warm(MediaController.AlbumEntry album) {
        if (album.photos.isEmpty()) return;
        int count = Math.min(album.photos.size(), ChatAttachAlertPhotoLayout.gridColumns() * 8);
        budget = ImageLoader.getInstance().galleryWarmupBudget();
        thumbPx = Math.min(ChatAttachAlertPhotoLayout.gridItemSize(chat.getFragmentView().getWidth()), (int) Math.sqrt(budget / (4 * count)));
        if (thumbPx < AndroidUtilities.dp(48)) return;
        thumbs = new ArrayList<>(album.photos.subList(0, count));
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
        if (albumScan != null) MediaController.cancelGalleryPreload(albumScan);
        if (refresh != null) refresh.cancel();
        session = albumScan = refresh = null;
        initialQuery = opening = pressed = false;
        thumbs = null;
        firstPage = null;
    }
}
