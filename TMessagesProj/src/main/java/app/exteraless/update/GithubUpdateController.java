package app.exteraless.update;

import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public final class GithubUpdateController {
    private static final int UNKNOWN_SOURCE_REQUEST = 0x5d17;
    private static final String AUTO_CHECK = "auto_check";
    private static final String NEXT_AUTO_CHECK = "next_auto_check";
    private static final String LAST_AUTO_OFFER = "last_auto_offer";
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> new Thread(r, "ExteraDive OTA"));

    private final Activity activity;
    private final Runnable autoCheck = () -> check(false);
    private GithubUpdateClient.Operation operation;
    private GithubUpdateSheet sheet;
    private File awaitingInstallPermission;
    private Runnable pendingResult;
    private boolean resumed;
    private boolean pendingManualCheck;
    private boolean showCheckResult;
    private boolean checking;

    public GithubUpdateController(Activity activity) {
        this.activity = activity;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("exteradive_ota", Context.MODE_PRIVATE);
    }

    public static boolean isAutoCheckEnabled(Context context) {
        return prefs(context).getBoolean(AUTO_CHECK, false);
    }

    public void setAutoCheckEnabled(boolean enabled) {
        if (enabled == isAutoCheckEnabled(activity)) {
            return;
        }
        prefs(activity).edit().putBoolean(AUTO_CHECK, enabled).remove(NEXT_AUTO_CHECK).apply();
        if (enabled) {
            check(false);
        } else {
            AndroidUtilities.cancelRunOnUIThread(autoCheck);
            if (checking && !showCheckResult) {
                cancelOperation();
                pendingResult = null;
            }
        }
    }

    public void onResume() {
        resumed = true;
        if (!canShow()) {
            return;
        }
        Runnable result = pendingResult;
        pendingResult = null;
        boolean manual = pendingManualCheck;
        pendingManualCheck = false;
        if (result != null) {
            result.run();
            if (!manual) {
                scheduleAutoCheck();
                return;
            }
        }
        check(manual);
    }

    public void onPause() {
        resumed = false;
        AndroidUtilities.cancelRunOnUIThread(autoCheck);
    }

    public void check(boolean manual) {
        if (!canShow()) {
            return;
        }
        if (!resumed) {
            pendingManualCheck |= manual;
            return;
        }
        if (!manual && !isAutoCheckEnabled(activity)) {
            return;
        }
        if (sheet != null || awaitingInstallPermission != null || pendingResult != null) {
            return;
        }
        if (operation != null) {
            if (manual && checking) {
                // A manual check can use the automatic request already in flight.
                showCheckResult = true;
                showSheet(GithubUpdateSheet::showChecking);
            }
            return;
        }
        if (!manual && autoCheckDelay() > 0) {
            scheduleAutoCheck();
            return;
        }
        AndroidUtilities.cancelRunOnUIThread(autoCheck);
        checking = true;
        showCheckResult = manual;
        GithubUpdateClient.Operation task = operation = new GithubUpdateClient.Operation();
        if (manual) {
            showSheet(GithubUpdateSheet::showChecking);
        }
        run(task, GithubUpdateClient::check, this::onCheckFinished);
    }

    private void onCheckFinished(GithubRelease release, Exception error) {
        checking = false;
        final boolean manual = showCheckResult;
        final boolean autoEnabled = isAutoCheckEnabled(activity);
        if (autoEnabled) {
            // Schedule from completion, not from when the activity becomes visible again.
            deferAutoCheck(error == null);
        }
        if (manual || (autoEnabled && release != null)) {
            deliver(() -> displayCheckResult(release, error, manual));
        }
        scheduleAutoCheck();
    }

    private void displayCheckResult(GithubRelease release, Exception error, boolean manual) {
        SharedPreferences preferences = prefs(activity);
        boolean autoEnabled = preferences.getBoolean(AUTO_CHECK, false);
        if (!manual && (!autoEnabled || autoCheckDelay() == 0)) {
            // A result queued while paused may already be stale on return.
            return;
        }
        if (release != null) {
            long offeredVersion = preferences.getLong(LAST_AUTO_OFFER, 0);
            if (manual || release.versionCode > offeredVersion) {
                showSheet(view -> view.showOffer(release, () -> download(release)));
                if (autoEnabled && release.versionCode > offeredVersion) {
                    preferences.edit().putLong(LAST_AUTO_OFFER, release.versionCode).apply();
                }
            }
        } else if (manual) {
            if (error == null) {
                showSheet(GithubUpdateSheet::showUpToDate);
            } else if (error instanceof GithubRelease.MissingAssetException missing) {
                showError(formatString(R.string.OEUpdateMissingAsset, missing.abi.id));
            } else {
                showError(getString(error instanceof GithubUpdateClient.UnsupportedBuildException
                        ? R.string.OEUpdateUnsupportedBuild : R.string.OEUpdateCheckFailed));
            }
        }
    }

    private void deferAutoCheck(boolean successful) {
        prefs(activity).edit().putLong(NEXT_AUTO_CHECK,
                GithubAutoCheckSchedule.nextCheck(System.currentTimeMillis(), successful)).apply();
    }

    private long autoCheckDelay() {
        return GithubAutoCheckSchedule.delay(System.currentTimeMillis(), prefs(activity).getLong(NEXT_AUTO_CHECK, 0));
    }

    private void scheduleAutoCheck() {
        AndroidUtilities.cancelRunOnUIThread(autoCheck);
        if (resumed && canShow() && isAutoCheckEnabled(activity) && operation == null
                && sheet == null && awaitingInstallPermission == null && pendingResult == null) {
            AndroidUtilities.runOnUIThread(autoCheck, autoCheckDelay());
        }
    }

    private void download(GithubRelease release) {
        if (!resumed || !canShow() || operation != null || sheet == null || sheet.isDismissed()) {
            return;
        }
        GithubUpdateClient.Operation task = operation = new GithubUpdateClient.Operation();
        GithubUpdateSheet view = sheet;
        view.showDownloading(release);
        run(task, (context, request) -> GithubUpdateClient.download(context, release, request, percent ->
                AndroidUtilities.runOnUIThread(() -> {
                    if (operation == task && sheet == view) {
                        view.setDownloadProgress(percent);
                    }
                })), (apk, error) -> deliver(() -> {
            if (apk != null) {
                showSheet(next -> next.showReady(release, () -> requestInstall(release, apk)));
            } else if (error instanceof GithubRelease.InvalidApkException) {
                showError(getString(R.string.OEUpdateInvalidApk));
            } else {
                showSheet(next -> next.showStatus(R.drawable.baseline_sync_problem_24, R.string.OEUpdateIssue,
                        getString(R.string.OEUpdateDownloadFailed), release, R.string.Retry, 0, () -> download(release)));
            }
        }));
    }

    private void requestInstall(GithubRelease release, File apk) {
        if (!resumed || !canShow()) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            showSheet(view -> view.showStatus(R.drawable.outline_shield_plain_24, R.string.OEUpdatePermissionTitle,
                    getString(R.string.OEUpdatePermissionNeeded), release, R.string.Settings, R.drawable.baseline_settings_24,
                    () -> openInstallSettings(apk)));
        } else {
            openInstaller(apk);
        }
    }

    private void openInstallSettings(File apk) {
        if (!resumed || !canShow() || awaitingInstallPermission != null) {
            return;
        }
        try {
            awaitingInstallPermission = apk;
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", activity.getPackageName(), null));
            activity.startActivityForResult(settings, UNKNOWN_SOURCE_REQUEST);
            dismissSheet();
        } catch (RuntimeException exception) {
            awaitingInstallPermission = null;
            showError(getString(R.string.OEUpdateInstallerFailed));
        }
    }

    public boolean onActivityResult(int requestCode) {
        if (requestCode != UNKNOWN_SOURCE_REQUEST) {
            return false;
        }
        File apk = awaitingInstallPermission;
        awaitingInstallPermission = null;
        if (apk != null && Build.VERSION.SDK_INT >= 26 && activity.getPackageManager().canRequestPackageInstalls()) {
            deliver(() -> openInstaller(apk));
        } else {
            scheduleAutoCheck();
        }
        return true;
    }

    private void openInstaller(File apk) {
        try {
            if (!apk.isFile()) {
                showError(getString(R.string.OEUpdateDownloadFailed));
                return;
            }
            Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".provider", apk);
            Intent install = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(install);
            dismissSheet();
        } catch (RuntimeException exception) {
            showError(getString(R.string.OEUpdateInstallerFailed));
        }
    }

    private boolean canShow() {
        return !activity.isFinishing() && !activity.isDestroyed()
                && !SharedConfig.appLocked && !SharedConfig.isWaitingForPasscodeEnter;
    }

    private void showError(CharSequence text) {
        showSheet(view -> view.showStatus(R.drawable.baseline_sync_problem_24, R.string.OEUpdateIssue, text));
    }

    private void showSheet(Consumer<GithubUpdateSheet> render) {
        if (sheet != null) {
            render.accept(sheet);
            return;
        }
        GithubUpdateSheet next = new GithubUpdateSheet(activity);
        render.accept(next);
        next.setOnHideListener(d -> onSheetDismissed(next));
        next.setOnDismissListener(d -> onSheetDismissed(next));
        sheet = next;
        next.show();
    }

    private void onSheetDismissed(GithubUpdateSheet previous) {
        if (sheet == previous) {
            sheet = null;
            pendingResult = null;
            if (checking && isAutoCheckEnabled(activity)) {
                deferAutoCheck(false);
            }
            cancelOperation();
            scheduleAutoCheck();
        }
    }

    private void dismissSheet() {
        GithubUpdateSheet previous = sheet;
        sheet = null;
        if (previous != null) {
            previous.skipDismissAnimation();
            previous.dismiss();
        }
    }

    private void cancelOperation() {
        checking = false;
        if (operation != null) {
            operation.cancel();
            operation = null;
        }
    }

    public void onAppLocked() {
        AndroidUtilities.cancelRunOnUIThread(autoCheck);
        cancelOperation();
        awaitingInstallPermission = null;
        pendingResult = null;
        pendingManualCheck = false;
        dismissSheet();
    }

    public void destroy() {
        resumed = false;
        onAppLocked();
    }

    private void deliver(Runnable result) {
        if (canShow()) {
            if (resumed) {
                result.run();
            } else {
                pendingResult = result;
            }
        }
    }

    private interface Work<T> {
        T run(Context context, GithubUpdateClient.Operation request) throws Exception;
    }

    private <T> void run(GithubUpdateClient.Operation task, Work<T> work, BiConsumer<T, Exception> callback) {
        Context context = activity.getApplicationContext();
        WORKER.execute(() -> {
            T value = null;
            Exception failure = null;
            try {
                task.ensureActive();
                value = work.run(context, task);
            } catch (Exception exception) {
                failure = exception;
            }
            final T result = value;
            final Exception error = failure;
            AndroidUtilities.runOnUIThread(() -> {
                if (operation != task) {
                    return;
                }
                operation = null;
                if (error != null) {
                    FileLog.d("GitHub OTA: " + error.getClass().getSimpleName());
                }
                if (canShow()) {
                    callback.accept(result, error);
                }
            });
        });
    }
}
