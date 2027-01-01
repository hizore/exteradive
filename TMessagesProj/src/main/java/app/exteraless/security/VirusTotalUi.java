package app.exteraless.security;

import android.app.Activity;
import android.text.InputType;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class VirusTotalUi {
    private static final ExecutorService WORKERS = Executors.newFixedThreadPool(2);
    private VirusTotalUi() { }
    private static String text(int id) { return LocaleController.getString(id); }

    public static boolean eligible(MessageObject message) {
        return message != null && message.getDocument() != null && message.isDocument()
                && !message.isVideo() && !message.isRoundVideo() && !message.isVoice()
                && !message.isMusic() && !message.isSticker() && !message.isAnimatedSticker();
    }

    public static void editKey(BaseFragment fragment, Runnable saved) {
        Activity activity = fragment.getParentActivity();
        if (activity == null) return;
        EditTextBoldCursor input = new EditTextBoldCursor(activity);
        input.setTextSize(16);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        input.setHint(text(R.string.DiveVirusTotalApiKey));
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setText(VirusTotalSettings.key());
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), 0);
        TextView info = new TextView(activity);
        info.setText(text(R.string.DiveVirusTotalKeyInfo));
        info.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        info.setTextSize(14);
        box.addView(info, LayoutHelper.createLinear(-1, -2, 0, 0, 0, 12));
        box.addView(input, LayoutHelper.createLinear(-1, 48));
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(text(R.string.DiveVirusTotalApiKey))
                .setView(box).setPositiveButton(text(R.string.Save), (d, which) -> { })
                .setNeutralButton(text(R.string.Delete), (d, which) -> {
                    try { VirusTotalSettings.save(""); } catch (Exception ignored) { }
                }).setNegativeButton(text(R.string.Cancel), null).create();
        fragment.showDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                String value = input.getText().toString().trim();
                VirusTotalSettings.save(value);
                dialog.dismiss();
                if (!value.isEmpty() && saved != null) saved.run();
            } catch (Exception error) { input.setError(text(R.string.DiveVirusTotalInvalidKey)); }
        });
    }

    public static void check(BaseFragment fragment, MessageObject message) {
        if (!eligible(message) || fragment.getParentActivity() == null) return;
        String key = VirusTotalSettings.key();
        if (key.isEmpty()) { editKey(fragment, () -> check(fragment, message)); return; }
        new Operation(fragment, message, key).start();
    }

    private static final class Operation implements NotificationCenter.NotificationCenterDelegate {
        private final BaseFragment fragment;
        private final MessageObject message;
        private final VirusTotalClient client;
        private AlertDialog progress;
        private volatile boolean cancelled;
        private Future<?> worker;
        private boolean internalDismiss;
        private String downloading;
        private File file;
        private String hash;
        private final Runnable downloadTimeout = () -> fail(new java.io.IOException("Download timeout"));

        Operation(BaseFragment fragment, MessageObject message, String key) {
            this.fragment = fragment; this.message = message; this.client = new VirusTotalClient(key);
        }

        void start() {
            showProgress(text(R.string.DiveVirusTotalHashing));
            file = localFile();
            if (file != null) { lookup(); return; }
            downloading = FileLoader.getAttachFileName(message.getDocument());
            NotificationCenter center = NotificationCenter.getInstance(message.currentAccount);
            center.addObserver(this, NotificationCenter.fileLoaded);
            center.addObserver(this, NotificationCenter.fileLoadFailed);
            progress.setMessage(text(R.string.DiveVirusTotalDownloading));
            AndroidUtilities.runOnUIThread(downloadTimeout, 10 * 60 * 1000);
            FileLoader.getInstance(message.currentAccount).loadFile(message.getDocument(), message, FileLoader.PRIORITY_HIGH, 0);
        }

        private File localFile() {
            String attach = message.messageOwner.attachPath;
            if (attach != null && !attach.isEmpty()) {
                File local = new File(attach);
                if (local.isFile()) return local;
            }
            File local = FileLoader.getInstance(message.currentAccount).getPathToMessage(message.messageOwner);
            return local.isFile() ? local : null;
        }

        @Override public void didReceivedNotification(int id, int account, Object... args) {
            if (cancelled || downloading == null || args.length == 0 || !downloading.equals(args[0])) return;
            detachDownload();
            if (id == NotificationCenter.fileLoadFailed) { fail(new java.io.IOException("Download failed")); return; }
            file = localFile();
            if (file == null && args.length > 1 && args[1] instanceof File && ((File) args[1]).isFile()) file = (File) args[1];
            if (file == null) { fail(new java.io.IOException("Missing downloaded file")); return; }
            progress.setMessage(text(R.string.DiveVirusTotalHashing));
            lookup();
        }

        private void detachDownload() {
            NotificationCenter center = NotificationCenter.getInstance(message.currentAccount);
            center.removeObserver(this, NotificationCenter.fileLoaded);
            center.removeObserver(this, NotificationCenter.fileLoadFailed);
            downloading = null;
            AndroidUtilities.cancelRunOnUIThread(downloadTimeout);
        }

        private void lookup() {
            worker = WORKERS.submit(() -> {
                try {
                    hash = client.sha256(file);
                    JSONObject report = client.lookup(hash);
                    ui(() -> { dismissProgress(); if (report == null) askUpload(); else showReport(report); });
                } catch (Exception error) { ui(() -> fail(error)); }
            });
        }

        private void askUpload() {
            String description = text(R.string.DiveVirusTotalUnknown) + "\n\nSHA-256\n" + hash;
            if (file.length() > VirusTotalClient.MAX_UPLOAD_BYTES) {
                alert(description + "\n\n" + text(R.string.DiveVirusTotalTooLarge)); return;
            }
            fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity()).setTitle("VirusTotal")
                    .setMessage(description + "\n\n" + text(R.string.DiveVirusTotalUploadPrivacy))
                    .setPositiveButton(text(R.string.DiveVirusTotalUpload), (d, which) -> upload())
                    .setNegativeButton(text(R.string.Cancel), null).create());
        }

        private void upload() {
            showProgress(text(R.string.DiveVirusTotalUploading));
            worker = WORKERS.submit(() -> {
                try {
                    String id = client.upload(file);
                    ui(() -> progress.setMessage(text(R.string.DiveVirusTotalAnalyzing)));
                    for (int attempt = 0; attempt < 60; attempt++) {
                        client.checkCancelled();
                        JSONObject analysis = client.analysis(id);
                        if ("completed".equals(analysis.optString("status"))) {
                            ui(() -> { dismissProgress(); showReport(analysis); }); return;
                        }
                        // Интервал учитывает ограничение публичного API в четыре запроса в минуту.
                        Thread.sleep(20000);
                    }
                    ui(() -> { dismissProgress(); alert(text(R.string.DiveVirusTotalPending)); });
                } catch (Exception error) { ui(() -> fail(error)); }
            });
        }

        private void showReport(JSONObject attributes) {
            JSONObject stats = attributes.optJSONObject("last_analysis_stats");
            if (stats == null) stats = attributes.optJSONObject("stats");
            if (stats == null) { alert(text(R.string.DiveVirusTotalPending)); return; }
            int total = 0;
            java.util.Iterator<String> keys = stats.keys();
            while (keys.hasNext()) total += stats.optInt(keys.next());
            String summary = String.format(Locale.getDefault(), text(R.string.DiveVirusTotalResult),
                    stats.optInt("malicious"), stats.optInt("suspicious"), stats.optInt("harmless"), stats.optInt("undetected"), total);
            long date = attributes.optLong("last_analysis_date", attributes.optLong("date", 0));
            if (date > 0) summary += "\n" + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(date * 1000));
            summary += VirusTotalClient.detections(attributes);
            alert(file.getName() + "\n\n" + summary + "\n\nSHA-256\n" + hash + "\n\n" + text(R.string.DiveVirusTotalResultInfo));
        }

        private void showProgress(String message) {
            progress = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER);
            progress.setMessage(message);
            progress.setCanCancel(true);
            fragment.showDialog(progress, d -> { if (!internalDismiss) cancel(); });
        }
        private void dismissProgress() {
            if (progress == null) return;
            internalDismiss = true;
            progress.dismiss();
            internalDismiss = false;
        }
        private void cancel() {
            cancelled = true; client.cancel(); detachDownload();
            if (worker != null) worker.cancel(true);
        }
        private void ui(Runnable action) {
            AndroidUtilities.runOnUIThread(() -> {
                Activity activity = fragment.getParentActivity();
                if (!cancelled && activity != null && !activity.isFinishing()) action.run();
                else cancel();
            });
        }
        private void fail(Exception error) {
            if (cancelled) return;
            detachDownload(); dismissProgress();
            int id = R.string.DiveVirusTotalNetworkError;
            if (error instanceof VirusTotalClient.ApiException) {
                int status = ((VirusTotalClient.ApiException) error).status;
                if (status == 401 || status == 403) id = R.string.DiveVirusTotalInvalidKey;
                else if (status == 429) id = R.string.DiveVirusTotalRateLimit;
            }
            alert(text(id));
        }
        private void alert(String message) {
            Activity activity = fragment.getParentActivity();
            if (cancelled || activity == null || activity.isFinishing()) return;
            TextView view = new TextView(activity);
            view.setText(message); view.setTextSize(14);
            view.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
            view.setTextIsSelectable(true);
            view.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), AndroidUtilities.dp(16));
            ScrollView scroll = new ScrollView(activity); scroll.addView(view);
            fragment.showDialog(new AlertDialog.Builder(activity).setTitle("VirusTotal").setView(scroll)
                    .setPositiveButton(text(R.string.OK), null).create());
        }
    }
}
