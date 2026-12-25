package io.github.nexalloy.activity;

import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Process;
import android.os.RemoteException;

// This process loads only the test APK. Keep it independent of target classes and Kotlin runtime.
public final class SmokeIsolatedService extends Service {
    public static final int MSG_CALL_PROVIDER = 1;
    public static final String KEY_ARG = "arg";
    public static final String KEY_RESULT_NON_NULL = "result_non_null";
    public static final String KEY_SERVICE_PID = "service_pid";
    public static final String KEY_SERVICE_UID = "service_uid";
    public static final String KEY_ERROR = "error";

    private final Messenger messenger = new Messenger(new Handler(Looper.getMainLooper(), msg -> {
        if (msg.what != MSG_CALL_PROVIDER || msg.replyTo == null) return false;
        Bundle data = new Bundle();
        data.putInt(KEY_SERVICE_PID, Process.myPid());
        data.putInt(KEY_SERVICE_UID, Process.myUid());
        try {
            Uri uri = Uri.parse("content://io.github.zailinn.ghostsew.diagnostics");
            Bundle result = getContentResolver().call(uri, "record_diagnostics",
                    msg.getData().getString(KEY_ARG), null);
            data.putBoolean(KEY_RESULT_NON_NULL, result != null);
        } catch (RuntimeException failure) {
            data.putString(KEY_ERROR, failure.getClass().getSimpleName());
        }
        Message reply = Message.obtain(null, MSG_CALL_PROVIDER);
        reply.setData(data);
        try {
            msg.replyTo.send(reply);
        } catch (RemoteException ignored) {
            // The instrumentation process already exited.
        }
        return true;
    }));

    @Override public IBinder onBind(Intent intent) {
        return messenger.getBinder();
    }
}
