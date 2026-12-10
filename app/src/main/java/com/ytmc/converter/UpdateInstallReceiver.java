package com.ytmc.converter;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.util.Log;

/**
 * Receives PackageInstaller session status for app updates.
 * On STATUS_PENDING_USER_ACTION the system confirmation UI is
 * launched from the sender the installer supplied; a notification
 * with the same pending intent is the fallback tap target.
 */
public class UpdateInstallReceiver extends BroadcastReceiver {

    private static final String TAG = "YtmcUpdate";
    public static final String ACTION_INSTALL_TRIGGER =
            "com.ytmc.converter.action.INSTALL_TRIGGER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (ACTION_INSTALL_TRIGGER.equals(intent.getAction())) {
            try {
                UpdateService service = new UpdateService(
                        context.getApplicationContext(),
                        new java.io.File(context.getFilesDir(), "data"));
                service.installDownloaded();
            } catch (Exception e) {
                Log.w(TAG, "INSTALL_TRIGGER_FAILED err=" + e);
                UpdateService.recordInstallResult(context, "downloaded",
                        UpdateService.userFacingInstallError(String.valueOf(e.getMessage())));
            }
            return;
        }
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Log.w(TAG, "INSTALL_STATUS status=" + status + " message=" + message);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm == null) {
                    UpdateService.recordInstallResult(context, "error",
                            "System install confirmation was not provided.");
                    return;
                }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent pending = PendingIntent.getActivity(
                        context, 0, confirm,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                try {
                    pending.send();
                    UpdateService.recordInstallResult(context, "installing", "");
                } catch (PendingIntent.CanceledException e) {
                    UpdateService.notifyInstallAction(context, pending);
                    UpdateService.recordInstallResult(context, "downloaded",
                            "Tap the update notification to confirm the install.");
                }
                break;
            }
            case PackageInstaller.STATUS_SUCCESS:
                UpdateService.recordInstallResult(context, "installed", "");
                UpdateService.notifyInstalled(context);
                break;
            default:
                // Keep the verified download so the user can retry
                // the install instead of downloading it again.
                UpdateService.recordInstallResult(context, "downloaded",
                        message == null || message.isEmpty()
                                ? "Install failed with status " + status
                                : message);
                break;
        }
    }
}
