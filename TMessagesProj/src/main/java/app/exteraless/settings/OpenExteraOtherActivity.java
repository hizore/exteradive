package app.exteraless.settings;
import org.telegram.tlgen.*;
import xyz.nextalone.nagram.NaConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.messenger.FileLog;
import android.widget.TextView;
import android.os.CountDownTimer;
import android.content.DialogInterface;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;



import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.LaunchActivity;

import com.google.gson.JsonObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.UUID;

import app.exteraless.backup.EtgBackup;
import app.exteraless.backup.EtgBackupUi;
import app.exteraless.feed.ui.FeedChannelsActivity;
import app.exteraless.general.GeneralConfig;

import app.exteraless.general.GeneralHelper;
import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.config.ConfigItem;
import tw.nekomimi.nekogram.helpers.AppRestartHelper;
import tw.nekomimi.nekogram.helpers.SettingsBackupHelper;
import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;
import tw.nekomimi.nekogram.ui.cells.HeaderCell;
import tw.nekomimi.nekogram.utils.AlertUtil;
import tw.nekomimi.nekogram.utils.FileUtil;
import tw.nekomimi.nekogram.utils.GsonUtil;

/**
 * Экран «Other» раздела openExtera — повторяет Other из exteraGram
 * (секция Google + управление настройками).
 */
public class OpenExteraOtherActivity extends BaseNekoSettingsActivity {

    private static final int ETG_IMPORT_REQUEST_CODE = 22;
    private static final long MAX_IMPORT_BYTES = 4L * 1024 * 1024;

    private int backupHeaderRow;
    private int cloudRow;
    private int virusTotalKeyRow;
    private int exportEtgRow;
    private int importEtgRow;
    private int backupDividerRow;

    private int feedRow;
    private int feedDividerRow;

    private int experimentalHeaderRow;
    private int localPremiumRow;
    private int noBlurMediaRow;
    private int crashReportsRow;
    private int contentCaptureRow;
    private int experimentalInfoRow;

    
    
    
    private int etgDividerRow;
    private int glyphRow;
    private int glyphDividerRow;
    private int diveLiteRow;
    private int resetSettingsRow;
    private int bottomDividerRow;

    public OpenExteraOtherActivity() {
        super();
    }

    @Override
    public boolean onFragmentCreate() {
        GeneralConfig.init();
        return super.onFragmentCreate();
    }

    @Override
    public void onResume() {
        super.onResume();
        // Проверка sensitive-контента ходит в MessagesController и не должна ронять
        // экран: исключение здесь уходило в обработчик, и «Ещё» просто не открывался.
        try {
            checkSensitiveContent();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    @Override
    public void onFragmentDestroy() {
        cancelDeleteAccountTimer();
        super.onFragmentDestroy();
    }

    @Override
    protected void updateRows() {
        super.updateRows();
        virusTotalKeyRow = addRow("virusTotalApiKey", "DiveVirusTotalApiKey");

        // Секции Google (Analytics + Crashlytics) здесь больше нет. Отправлять
        // было нечего: shouldEnableCrashlytics требует applicationId
        // «nu.gpu.nagram», а у нас com.exteraless.app — переключатель стоял
        // мёртвым. На его месте вход в настройки NagramX, выключенный по
        // умолчанию.
        googleHeaderRow = addRow("googleHeader");
        crashReportsRow = -1; // экстерадив: отсылка отчётов скрыта (целиком)
        contentCaptureRow = addRow("contentCapture");
        // contentCaptureRow = -1; // экстерадив: запрос системного доступа к тексту скрыт
        googleDividerRow = addRow();

        nagramHeaderRow = addRow("nagramHeader");
        nagramSettingsRow = -1;
        ayuMomentsRow = addRow("ayuMoments");
        // Функции DiveGram/DiveLite - в разделе «Дополнительно», рядом с AyuMoments.
        diveLiteRow = addRow("diveLite");
        nagramDividerRow = addRow();

        experimentalHeaderRow = addRow("experimentalHeader");
        localPremiumRow = addRow("localPremium");
        unlimitedPinnedDialogsRow = -1;
        voiceEnhancementsRow = -1;
        enhancedVideoBitrateRow = -1;
        sensitiveContentRow = addRow("sensitiveDisableFiltering", "SensitiveDisableFiltering");
        experimentalDividerRow = addRow();

        backupHeaderRow = addRow("backupHeader");
        cloudRow = addRow("cloud");
        exportEtgRow = addRow("exportEtgSettings");
        importEtgRow = addRow("importEtgSettings");
        backupDividerRow = addRow();

        feedRow = addRow("feedChannels");
        feedDividerRow = addRow();

        experimentalHeaderRow = addRow("experimentalHeader");
        localPremiumRow = addRow("localPremium");
        noBlurMediaRow = addRow("noBlurMedia");
        crashReportsRow = addRow("crashReports");
        contentCaptureRow = addRow("contentCapture");
        experimentalInfoRow = addRow();

        resetSettingsRow = addRow("resetSettings");
        bottomDividerRow = addRow();
    }

    @Override
    protected String getActionBarTitle() {
        return getString(R.string.OpenExteraOther);
    }

    @Override
    public int getSearchGuid() {
        return 23000;
    }

    @Override
    public int getSearchIcon() {
        return R.drawable.msg_fave;
    }

    @Override
    public String getSearchPrefix() {
        return "OEGeneral";
    }

    @Override
    protected String getKey() {
        return "exteraless_other";
    }

    @Override
    protected BaseListAdapter createAdapter(Context context) {
        return new ListAdapter(context);
    }

    @Override
    protected void onItemClick(View view, int position, float x, float y) {
        if (position == virusTotalKeyRow) {
            app.exteraless.security.VirusTotalUi.editKey(this, null);
            return;
        }
        if (position == cloudRow) {
            presentFragment(new OpenExteraCloudActivity());
        } else if (position == exportEtgRow) {
            exportEtgSettings();
        } else if (position == importEtgRow) {
            openEtgFilePicker();
        } else if (position == feedRow) {
            presentFragment(new FeedChannelsActivity());
        } else if (position == localPremiumRow) {
            toggleCheck(view, NekoConfig.localPremium);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        } else if (position == noBlurMediaRow) {
            toggleCheck(view, GeneralConfig.noBlurMedia);
            if (getParentLayout() != null) {
                getParentLayout().rebuildAllFragmentViews(false, false);
            }
        } else if (position == crashReportsRow) {
            boolean enabled = GeneralConfig.crashReports.toggleConfigBool();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(enabled);
            }
        } else if (position == contentCaptureRow) {
            toggleCheck(view, GeneralConfig.contentCapture);
            GeneralHelper.applyContentCapture(getParentActivity());
        } else if (position == nagramSettingsRow) {
            boolean enabled = GeneralConfig.showNagramSettings.toggleConfigBool();
            if (view instanceof TextCheckCell) {
                ((TextCheckCell) view).setChecked(enabled);
            }
            // Строка появляется и исчезает в общем списке настроек, а он уже
            // построен и на свои уведомления её не пересобирает — поэтому
            // пересобираем вьюхи стека целиком, как это делают остальные
            // настройки, меняющие чужие экраны.
            if (getParentLayout() != null) {
                getParentLayout().rebuildAllFragmentViews(false, false);
            }
        } else if (position == ayuMomentsRow) {
            presentFragment(new OpenExteraAyuMomentsActivity());
        } else if (position == localPremiumRow) {
            toggleCheck(view, NekoConfig.localPremium);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.mainUserInfoChanged);
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        } else if (position == unlimitedPinnedDialogsRow) {
            toggleCheck(view, NekoConfig.unlimitedPinnedDialogs);
        } else if (position == voiceEnhancementsRow) {
            toggleCheck(view, NaConfig.INSTANCE.getNoiseSuppressAndVoiceEnhance());
        } else if (position == enhancedVideoBitrateRow) {
            toggleCheck(view, NaConfig.INSTANCE.getEnhancedVideoBitrate());
        } else if (position == sensitiveContentRow) {
            toggleSensitiveContent(view);
        } else if (position == exportEtgRow) {
            exportEtgSettings();
        } else if (position == importEtgRow) {
            openEtgFilePicker();
        } else if (position == glyphRow) {
            presentFragment(new OpenExteraGlyphActivity());
        } else if (position == diveLiteRow) {
            presentFragment(new OpenExteraDiveFeaturesActivity());
        } else if (position == resetSettingsRow) {
            showResetSettingsDialog();
        }
    }

    private void toggleCheck(View view, ConfigItem config) {
        boolean enabled = config.toggleConfigBool();
        if (view instanceof TextCheckCell) {
            ((TextCheckCell) view).setChecked(enabled);
        }
    }

    private void exportEtgSettings() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity, getResourceProvider());
        builder.setTitle(getString(R.string.OEGeneralExportEtgSettings));
        builder.setItems(new CharSequence[]{
                getString(R.string.OEGeneralExportFormatFull),
                getString(R.string.OEGeneralExportFormatExtera)
        }, (dialog, which) -> {
            if (which == 0) {
                SettingsBackupHelper.backupSettings(activity, getResourceProvider());
            } else {
                EtgBackupUi.export(this);
            }
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        showDialog(builder.create());
    }

    private void openEtgFilePicker() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(intent, ETG_IMPORT_REQUEST_CODE);
        } catch (Exception e) {
            AlertUtil.showSimpleAlert(getParentActivity(), e);
        }
    }

    /**
     * Выбранный файл копируется в кэш под своим расширением: провайдер отдаёт content://,
     * а читать бэкап удобнее обычным файлом.
     */
    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (requestCode != ETG_IMPORT_REQUEST_CODE) {
            super.onActivityResultFragment(requestCode, resultCode, data);
            return;
        }
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        Utilities.globalQueue.postRunnable(() -> {
            String name = MediaController.getFileName(uri);
            boolean json = name != null && name.toLowerCase(Locale.ROOT).endsWith(".json");
            File file = new File(AndroidUtilities.getCacheDir(),
                    UUID.randomUUID().toString().replace("-", "") + (json ? ".nekox-settings.json" : EtgBackup.EXTENSION));
            JsonObject parsed = null;
            Exception failure = null;
            try (InputStream input = ApplicationLoader.applicationContext.getContentResolver().openInputStream(uri)) {
                if (input == null) {
                    return;
                }
                try (OutputStream output = new FileOutputStream(file)) {
                    byte[] buffer = new byte[4096];
                    long total = 0;
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        total += read;
                        if (total > MAX_IMPORT_BYTES) {
                            throw new IOException("File is too large");
                        }
                        output.write(buffer, 0, read);
                    }
                    output.flush();
                }
                parsed = json ? GsonUtil.toJsonObject(FileUtil.readUtf8String(file)) : EtgBackup.readBackup(file);
            } catch (Exception e) {
                failure = e;
            } finally {
                file.delete();
            }
            final JsonObject backup = parsed;
            final Exception error = failure;
            AndroidUtilities.runOnUIThread(() -> {
                Activity activity = getParentActivity();
                if (activity == null) {
                    return;
                }
                if (error != null) {
                    AlertUtil.showSimpleAlert(activity, error);
                } else if (json) {
                    SettingsBackupHelper.importSettings(activity, backup);
                } else {
                    EtgBackupUi.confirmImport(this, backup);
                }
            });
        });
    }

    private void showResetSettingsDialog() {
        Activity activity = getParentActivity();
        if (activity == null) {
            return;
        }
        AlertUtil.showConfirm(activity,
                getString(R.string.OEGeneralResetSettings),
                getString(R.string.OEGeneralResetSettingsInfo),
                R.drawable.msg_reset,
                getString(R.string.OEGeneralResetSettings),
                true,
                () -> {
                    GeneralHelper.resetAllSettings();
                    LocaleController.getInstance().recreateFormatters();
                    // Ресурсы темы надо перечитать: иначе не подхватятся радиусы и цвета,
                    // сброшенные вместе с настройками.
                    Theme.reloadAllResources(activity);
                    if (getParentLayout() != null) {
                        getParentLayout().rebuildAllFragmentViews(false, false);
                    }
                    getNotificationCenter().postNotificationName(NotificationCenter.mainUserInfoChanged);
                    getNotificationCenter().postNotificationName(NotificationCenter.dialogFiltersUpdated);
                    getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
                    // У exteraGram бюллетень именно «ошибочный» (красный) — это предупреждение, а не успех.
                    BulletinFactory.of(OpenExteraOtherActivity.this)
                            .createErrorBulletin(getString(R.string.OEGeneralResetSettingsDone))
                            .show();
                    AppRestartHelper.triggerRebirth(activity, new Intent(activity, LaunchActivity.class));
                });
    }

    private class ListAdapter extends BaseListAdapter {

        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        public void onBindViewHolder(RecyclerView.ViewHolder holder, int position, boolean partial) {
            switch (holder.getItemViewType()) {
                case TYPE_HEADER: {
                    HeaderCell cell = (HeaderCell) holder.itemView;
                    if (position == backupHeaderRow) {
                        cell.setText(getString(R.string.OEGeneralBackupHeader));
                    } else if (position == experimentalHeaderRow) {
                        cell.setText(getString(R.string.Experimental));
                    }
                    break;
                }
                case TYPE_CHECK: {
                    TextCheckCell cell = (TextCheckCell) holder.itemView;
                    cell.setEnabled(true, null);
                    if (position == localPremiumRow) {
                        cell.setTextAndValueAndCheck(getString(R.string.localPremium),
                                getString(R.string.OELocalPremiumInfo), NekoConfig.localPremium.Bool(), true, true);
                        cell.setIcon(R.drawable.msg_fave);
                    } else if (position == noBlurMediaRow) {
                        cell.setTextAndValueAndCheck(getString(R.string.OEGeneralNoBlurMedia),
                                getString(R.string.OEGeneralNoBlurMediaInfo), GeneralConfig.noBlurMedia(), true, true);
                        cell.setIcon(R.drawable.msg_spoiler_off);
                    } else if (position == crashReportsRow) {
                        cell.setTextAndCheck(getString(R.string.OEGeneralCrashReports),
                                GeneralConfig.crashReports(), true);
                        cell.setIcon(R.drawable.msg_report);
                    } else if (position == contentCaptureRow) {
                        cell.setTextAndValueAndCheck(getString(R.string.OEGeneralContentCapture),
                                getString(R.string.OEGeneralContentCaptureInfo), GeneralConfig.contentCapture(), true, false);
                        cell.setIcon(R.drawable.msg_photo_text_framed3);
                    }
                    break;
                }
                case TYPE_TEXT: {
                    TextCell cell = (TextCell) holder.itemView;
                    cell.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_windowBackgroundWhiteBlackText);
                    if (position == virusTotalKeyRow) {
                        cell.setTextAndIcon(getString(R.string.DiveVirusTotalApiKey), R.drawable.msg_virustotal, true);
                    } else if (position == cloudRow) {
                        cell.setTextAndIcon(getString(R.string.OECloudTitle), R.drawable.cloud_sync, true);
                    } else if (position == exportEtgRow) {
                        cell.setTextAndIcon(getString(R.string.OEGeneralExportEtgSettings), R.drawable.msg_shareout, true);
                    } else if (position == importEtgRow) {
                        cell.setTextAndIcon(getString(R.string.OEGeneralImportEtgSettings), R.drawable.msg_download, false);
                    } else if (position == feedRow) {
                        cell.setTextAndIcon(getString(R.string.FeedSettings), R.drawable.ic_feed, false);
                    } else if (position == diveLiteRow) {
                        cell.setColors(Theme.key_windowBackgroundWhiteGrayIcon, Theme.key_windowBackgroundWhiteBlackText);
                        cell.setTextAndIcon(getString(R.string.OEDiveTitle), R.drawable.baseline_stars_24, false);
                    } else if (position == resetSettingsRow) {
                        cell.setTextAndIcon(getString(R.string.OEGeneralResetSettings), R.drawable.msg_reset, false);
                    }
                    break;
                }
                case TYPE_INFO_PRIVACY: {
                    TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                    boolean bottom = position == bottomDividerRow;
                    if (position == glyphDividerRow) {
                        cell.setText(getString(R.string.OEGlyphInfo));
                    } else {
                        cell.setText(null);
                    }
                    cell.setBackground(Theme.getThemedDrawable(mContext,
                            bottom ? R.drawable.greydivider_bottom : R.drawable.greydivider,
                            Theme.key_windowBackgroundGrayShadow));
                    break;
                }
            }
        }

        @Override
        public int getItemViewType(int position) {
            if (position == virusTotalKeyRow) return TYPE_TEXT;
            if (position == backupHeaderRow || position == experimentalHeaderRow) {
                return TYPE_HEADER;
            } else if (position == backupDividerRow || position == feedDividerRow) {
                return TYPE_SHADOW;
            } else if (position == experimentalInfoRow || position == bottomDividerRow) {
                return TYPE_INFO_PRIVACY;
            } else if (position == cloudRow || position == exportEtgRow || position == importEtgRow
                    || position == feedRow || position == resetSettingsRow
                    || position == diveLiteRow) {
                return TYPE_TEXT;
            }
            return TYPE_CHECK;
        }
    }

    private static final long DELETE_ACCOUNT_DELAY = 30_000L;
private int googleHeaderRow;
private int googleDividerRow;
private int nagramHeaderRow;
private int nagramSettingsRow;
private int ayuMomentsRow;
private int nagramDividerRow;
private int unlimitedPinnedDialogsRow;
private int voiceEnhancementsRow;
private int enhancedVideoBitrateRow;
private int sensitiveContentRow;
private int experimentalDividerRow;
private boolean sensitiveEnabled;
private boolean sensitiveCanChange;
private int deleteAccountRow;
private CountDownTimer deleteAccountTimer;
private void checkSensitiveContent() {

        TLGen_account_ContentSettings cached = getMessagesController().getContentSettings();

        if (cached != null) {

            applySensitiveContent(cached);

        } else {

            sensitiveEnabled = getMessagesController().showSensitiveContent();

            bindSensitiveCell();

        }

        getMessagesController().getContentSettings(settings -> {

            if (settings != null) {

                applySensitiveContent(settings);

            }

        });

    }
private void applySensitiveContent(TLGen_account_ContentSettings settings) {

        if (sensitiveEnabled == settings.sensitive_enabled && sensitiveCanChange == settings.sensitive_can_change) {

            return;

        }

        sensitiveEnabled = settings.sensitive_enabled;

        sensitiveCanChange = settings.sensitive_can_change;

        bindSensitiveCell();

    }
private void bindSensitiveCell() {

        if (listView == null || sensitiveContentRow < 0) {

            return;

        }

        RecyclerView.ViewHolder holder = listView.findViewHolderForAdapterPosition(sensitiveContentRow);

        if (holder != null && holder.itemView instanceof TextCheckCell) {

            TextCheckCell cell = (TextCheckCell) holder.itemView;

            cell.setChecked(sensitiveEnabled);

            cell.setEnabled(sensitiveCanChange, null);

        }

    }
private void toggleSensitiveContent(View view) {

        if (!sensitiveCanChange || getParentActivity() == null) {

            return;

        }

        sensitiveEnabled = !sensitiveEnabled;

        getMessagesController().setContentSettings(sensitiveEnabled);

        if (view instanceof TextCheckCell) {

            ((TextCheckCell) view).setChecked(sensitiveEnabled);

        }

    }
private void showDeleteAccountDialog() {

        if (getParentActivity() == null) {

            return;

        }

        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());

        builder.setTitle(getString(R.string.OEGeneralDeleteAccount));

        builder.setMessage(getString(R.string.TosDeclineDeleteAccount));

        builder.setPositiveButton(getString(R.string.Deactivate), (dialog, which) -> deleteAccount());

        builder.setNegativeButton(getString(R.string.Cancel), null);



        AlertDialog dialog = builder.create();

        dialog.setOnShowListener(d -> {

            View button = dialog.getButton(DialogInterface.BUTTON_POSITIVE);

            if (!(button instanceof TextView)) {

                return;

            }

            TextView textView = (TextView) button;

            textView.setTextColor(Theme.getColor(Theme.key_text_RedBold));

            textView.setEnabled(false);

            CharSequence text = textView.getText();

            cancelDeleteAccountTimer();

            deleteAccountTimer = new CountDownTimer(DELETE_ACCOUNT_DELAY, 100L) {

                @Override

                public void onTick(long millisUntilFinished) {

                    textView.setText(String.format(Locale.getDefault(), "%s • %d",

                            text, (millisUntilFinished / 1000) + 1));

                }



                @Override

                public void onFinish() {

                    textView.setText(text);

                    textView.setEnabled(true);

                }

            };

            deleteAccountTimer.start();

        });

        // Слушателя ставим через showDialog: BaseFragment.showDialog (:834) затирает

        // тот, что назначен диалогу напрямую.

        showDialog(dialog, d -> cancelDeleteAccountTimer());

    }
private void cancelDeleteAccountTimer() {

        if (deleteAccountTimer != null) {

            deleteAccountTimer.cancel();

            deleteAccountTimer = null;

        }

    }
private void deleteAccount() {

        if (getParentActivity() == null) {

            return;

        }

        AlertDialog progressDialog = new AlertDialog(getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER);

        progressDialog.setCanCancel(false);

        progressDialog.show();

        // Пауза exteraGram перед запросом: спиннер успевает появиться, а не мигнуть.

        AndroidUtilities.runOnUIThread(() -> {

            TLMethod_account_deleteAccount_layer142 req = new TLMethod_account_deleteAccount_layer142();

            req.reason = "openExtera";

            getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {

                try {

                    progressDialog.dismiss();

                } catch (Exception e) {

                    FileLog.e(e);

                }

                if (TLGen_Bool.boolTrue.is(response)) {

                    getMessagesController().performLogout(0);

                    return;

                }

                if (error != null && error.code == -1000) {

                    return;

                }

                if (getParentActivity() == null) {

                    return;

                }

                String message = getString(R.string.ErrorOccurred);

                if (error != null) {

                    message = message + "\n" + error.text;

                }

                AlertDialog.Builder alert = new AlertDialog.Builder(getParentActivity());

                alert.setTitle(getString(R.string.AppName));

                alert.setMessage(message);

                alert.setPositiveButton(getString(R.string.OK), null);

                showDialog(alert.create());

            }));

        }, 500);

    }
}
