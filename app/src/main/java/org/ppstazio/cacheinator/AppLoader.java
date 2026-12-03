package org.ppstazio.cacheinator;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import java.text.CollationKey;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Legge l'elenco delle app fuori dal main thread e lo consegna sul main thread.
 *
 * Non e' lavoro trascurabile: il nome e l'icona di ogni app si ottengono aprendo le risorse
 * del suo APK, quindi sono accessi al disco, e con un centinaio di app farlo mentre si scorre
 * la lista bloccherebbe l'interfaccia.
 */
final class AppLoader {

    interface Callback {
        void onLoaded(List<UserApp> apps);
    }

    /** Il nome gia' preparato per il confronto, per non rifare il lavoro a ogni paragone. */
    private static final class Sortable {
        final UserApp app;
        final CollationKey key;

        Sortable(UserApp app, CollationKey key) {
            this.app = app;
            this.key = key;
        }
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    void load(Context context, final Callback callback) {
        final Context application = context.getApplicationContext();
        worker.execute(new Runnable() {
            @Override
            public void run() {
                deliver(callback, read(application));
            }
        });
    }

    void shutdown() {
        worker.shutdownNow();
    }

    /**
     * Le app che l'utente puo' spuntare: quelle che ha installato lui, piu' quelle
     * preinstallate che ha poi aggiornato — Chrome, Maps, YouTube e simili, che sono proprio
     * quelle che accumulano piu' cache. Restano fuori le app di sistema mai aggiornate, per
     * non andare a toccare il sistema, e Cacheinator stessa, perche' interrompere se stessa
     * ucciderebbe il servizio a meta' sequenza.
     */
    private List<UserApp> read(Context context) {
        PackageManager packages = context.getPackageManager();
        List<ApplicationInfo> installed =
                packages.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L));
        String self = context.getPackageName();
        Collator collator = Collator.getInstance(Locale.ITALIAN);
        collator.setStrength(Collator.SECONDARY);
        List<Sortable> sortable = new ArrayList<>();
        for (ApplicationInfo info : installed) {
            boolean preinstalled = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean updated = (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
            if ((preinstalled && !updated) || self.equals(info.packageName)) {
                continue;
            }
            String label = String.valueOf(info.loadLabel(packages));
            sortable.add(new Sortable(
                    new UserApp(info.packageName, label, info.loadIcon(packages)),
                    collator.getCollationKey(label)));
        }
        Collections.sort(sortable, new Comparator<Sortable>() {
            @Override
            public int compare(Sortable first, Sortable second) {
                return first.key.compareTo(second.key);
            }
        });
        List<UserApp> apps = new ArrayList<>(sortable.size());
        for (Sortable entry : sortable) {
            apps.add(entry.app);
        }
        return apps;
    }

    private void deliver(final Callback callback, final List<UserApp> apps) {
        main.post(new Runnable() {
            @Override
            public void run() {
                callback.onLoaded(apps);
            }
        });
    }
}
