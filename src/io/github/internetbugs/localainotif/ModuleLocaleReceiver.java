package io.github.internetbugs.localainotif;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Android delivers both system and per-app locale changes, including changes made in Settings. */
public final class ModuleLocaleReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_LOCALE_CHANGED.equals(intent.getAction())) return;
        context.sendBroadcast(new Intent(Config.ACTION_MODULE_LANGUAGE_CHANGED)
                .setPackage("com.android.systemui").addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY));
        InferenceProvider.requestTileRefresh(context);
    }
}
