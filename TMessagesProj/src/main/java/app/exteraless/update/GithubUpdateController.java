package app.exteraless.update;

import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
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
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> new Thread(r, "ExteraDive OTA"));
    private static boolean launchedInProcess;

    private final Activity activity;
    private final GithubLaunchCheck launchCheck = new GithubLaunchCheck();
    private GithubUpdateClient.Operation operation;
    private GithubUpdateSheet sheet;
    private File awaitingInstallPermission;
    private Runnable pendingResult;
    private boolean resumed;
    private boolean pendingManualCheck;
    private boolean checkingOnLaunch;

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
        prefs(activity).edit().putBoolean(AUTO_CHECK, enabled).apply();
        if (!enabled) {
            discardLaunchCheck();
        }
    }

    public void onActivityCreated(boolean restoringState) {
        launchCheck.prepare(restoringState, launchedInProcess, isAutoCheckEnabled(activity));
        launchedInProcess = true;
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
        }
        if (manual) {
            checkManually();
        } else {
            checkOnLaunch();
        }
    }

    public void onPause() {
        resumed = false;
        discardLaunchCheck();
    }

    public void checkManually() {
        if (!canShow()) {
            return;
        }
        discardLaunchCheck();
        if (!resumed) {
            pendingManualCheck = true;
            return;
        }
        if (!isBusy()) {
            startCheck(true);
        }
    }

    public void onAppUnlocked() {
        checkOnLaunch();
    }

    private void checkOnLaunch() {
        if (launchCheck.startIfReady(resumed && canShow(), SystemClock.elapsedRealtime())
                && isAutoCheckEnabled(activity) && !isBusy()) {
            startCheck(false);
        }
    }

    private boolean isBusy() {
        return operation != null || sheet != null || awaitingInstallPermission != null || pendingResult != null;
    }

    private void discardLaunchCheck() {
        launchCheck.discard();
        if (checkingOnLaunch) {
            cancelOperation();
        }
    }

    private void startCheck(boolean manual) {
        checkingOnLaunch = !manual;
        GithubUpdateClient.Operation task = operation = new GithubUpdateClient.Operation();
        if (manual) {
            showSheet(GithubUpdateSheet::showChecking);
        }
        run(task, "metadata", (context, request) -> GithubUpdateClient.check(context, request, GithubLaunchCheck.WINDOW_MILLIS), (release, error) -> {
            checkingOnLaunch = false;
            if (manual) {
                deliver(() -> displayManualCheckResult(release, error));
            } else if (launchCheck.takeOffer(resumed && release != null && isAutoCheckEnabled(activity),
                    SystemClock.elapsedRealtime())) {
                // Never queue a launch offer for delivery on a later resume.
                showOffer(release);
            }
        });
    }

    private void displayManualCheckResult(GithubRelease release, Exception error) {
        if (release != null) {
            showOffer(release);
        } else if (error == null) {
            showSheet(GithubUpdateSheet::showUpToDate);
        } else if (error instanceof GithubRelease.MissingAssetException missing) {
            showError(formatString(R.string.OEUpdateMissingAsset, missing.abi.id));
        } else if (error instanceof GithubUpdateClient.UnsupportedBuildException) {
            showError(getString(R.string.OEUpdateUnsupportedBuild));
        } else {
            showSheet(view -> view.showStatus(R.drawable.baseline_sync_problem_24, R.string.OEUpdateIssue,
                    getString(R.string.OEUpdateCheckFailed), null, R.string.Retry, 0, () -> {
                        if (resumed && canShow() && operation == null && sheet == view && !view.isDismissed()) {
                            startCheck(true);
                        }
                    }));
        }
    }

    private void showOffer(GithubRelease release) {
        showSheet(view -> view.showOffer(release, () -> download(release)));
    }

    private void download(GithubRelease release) {
        if (!resumed || !canShow() || operation != null || sheet == null || sheet.isDismissed()) {
            return;
        }
        GithubUpdateClient.Operation task = operation = new GithubUpdateClient.Operation();
        GithubUpdateSheet view = sheet;
        view.showDownloading(release);
        run(task, "download", (context, request) -> GithubUpdateClient.download(context, release, request, percent ->
                AndroidUtilities.runOnUIThread(() -> {
                    if (operation == task && sheet == view) {
                        view.setDownloadProgress(percent);
                    }
                })), (apk, error) -> deliver(() -> {
            if (apk != null) {
                showSheet(next -> next.showReady(release, () -> requestInstall(release, apk)));
            } else if (isVerificationError(error)) {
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
            cancelOperation();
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
        checkingOnLaunch = false;
        if (operation != null) {
            operation.cancel();
            operation = null;
        }
    }

    public void onAppLocked() {
        cancelOperation();
        awaitingInstallPermission = null;
        pendingResult = null;
        pendingManualCheck = false;
        dismissSheet();
    }

    public void destroy() {
        resumed = false;
        launchCheck.discard();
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

    private static boolean isVerificationError(Throwable error) {
        return error instanceof GithubRelease.InvalidApkException && !(error instanceof GithubRelease.IncompleteApkException);
    }

    private static String errorCode(Throwable error) {
        // Don't log request URLs: asset redirects can contain signed CDN parameters.
        return error instanceof GithubUpdateClient.HttpStatusException ? error.getMessage() : error.getClass().getSimpleName();
    }

    private <T> void run(GithubUpdateClient.Operation task, String phase, Work<T> work, BiConsumer<T, Exception> callback) {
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
                    FileLog.d("GitHub OTA [" + (isVerificationError(error) ? "verify" : phase) + "]: " + errorCode(error));
                    for (Throwable primaryError : error.getSuppressed()) {
                        FileLog.d("GitHub OTA [" + phase + ", primary route]: " + errorCode(primaryError));
                    }
                }
                if (canShow()) {
                    callback.accept(result, error);
                }
            });
        });
    }
}
