package org.ppstazio.cacheinator;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.net.Uri;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * I testi dei tasti delle Impostazioni, letti dalle Impostazioni stesse invece che scritti
 * qui dentro.
 *
 * Il motivo e' doppio. Arrivano gia' nella lingua del telefono e con le parole esatte di
 * questa ROM, perche' quando si chiedono le risorse di un'altra app Android tiene conto anche
 * delle sovrascritture del produttore. E soprattutto non c'e' nessuna frase inventata da noi
 * con cui prendere il tasto sbagliato: nella pagina di una app il tasto che disinstalla sta
 * accanto a quello che forza l'interruzione, e nella pagina dell'archiviazione quello che
 * cancella i dati sta accanto a quello che svuota la cache.
 *
 * Se anche un solo testo non si risolve, {@link #read} restituisce null e la sequenza non
 * parte: su questa schermata tirare a indovinare non e' un rischio accettabile. L'unica
 * eccezione e' l'interruttore della batteria, che serve a un solo passo: se manca, fallisce
 * quel passo e basta.
 */
final class SettingsText {

    /** Le voci e i tasti che il servizio puo' premere. */
    private static final String[] NEEDED = {
            "force_stop", "force_stop_dlg_title", "dlg_ok",
            "storage_settings_for_app", "clear_cache_btn_text", "computing_size"
    };

    /** I tasti da non sfiorare, e che bastano a fermare tutto se compaiono dove non devono. */
    private static final String[] FORBIDDEN = {
            "uninstall_text", "disable_text", "clear_user_data_text", "dlg_delete"
    };

    /**
     * L'interruttore «Consenti l'utilizzo in background» della pagina della batteria di una
     * app. E' facoltativo: serve solo al passo della batteria, e se manca e' giusto che
     * fallisca quel passo e non che si fermi tutto il resto.
     */
    private static final String BACKGROUND_USAGE =
            "manager_battery_usage_allow_background_usage_title";

    final String settingsPackage;
    final String forceStop;
    final String forceStopTitle;
    final String ok;
    final String storageAndCache;
    final String clearCache;
    final String computing;
    final List<String> forbidden;
    /** Null se queste Impostazioni non lo hanno: vedi {@link #BACKGROUND_USAGE}. */
    final String backgroundUsage;

    private SettingsText(String settingsPackage, String[] needed, List<String> forbidden,
                         String backgroundUsage) {
        this.settingsPackage = settingsPackage;
        this.forceStop = needed[0];
        this.forceStopTitle = needed[1];
        this.ok = needed[2];
        this.storageAndCache = needed[3];
        this.clearCache = needed[4];
        this.computing = needed[5];
        this.forbidden = forbidden;
        this.backgroundUsage = backgroundUsage;
    }

    /**
     * Il pacchetto delle Impostazioni di questo telefono, oppure null. Non e' scritto nel
     * codice: lo si chiede ad Android, domandandogli chi sa aprire la pagina di dettaglio di
     * una app.
     */
    static String settingsPackage(Context context) {
        Intent probe = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.getPackageName(), null));
        ResolveInfo handler = context.getPackageManager().resolveActivity(probe, 0);
        if (handler == null || handler.activityInfo == null) {
            Log.w(MainActivity.TAG, "nessuna app sa aprire la pagina di dettaglio delle app");
            return null;
        }
        return handler.activityInfo.packageName;
    }

    /**
     * Legge i testi dalle Impostazioni di questo telefono, oppure restituisce null se non ci
     * riesce.
     */
    static SettingsText read(Context context) {
        PackageManager packages = context.getPackageManager();
        String settingsPackage = settingsPackage(context);
        if (settingsPackage == null) {
            return null;
        }
        Resources resources;
        try {
            resources = packages.getResourcesForApplication(settingsPackage);
        } catch (PackageManager.NameNotFoundException e) {
            Log.w(MainActivity.TAG, "risorse delle impostazioni non leggibili", e);
            return null;
        }
        String[] needed = new String[NEEDED.length];
        for (int i = 0; i < NEEDED.length; i++) {
            needed[i] = string(resources, settingsPackage, NEEDED[i]);
            if (needed[i] == null) {
                return null;
            }
        }
        List<String> forbidden = new ArrayList<>();
        for (String name : FORBIDDEN) {
            String text = string(resources, settingsPackage, name);
            if (text == null) {
                return null;
            }
            forbidden.add(text);
        }
        String backgroundUsage = string(resources, settingsPackage, BACKGROUND_USAGE);
        Log.i(MainActivity.TAG, "testi letti da " + settingsPackage + ": "
                + Arrays.toString(needed) + "; da non premere mai: " + forbidden
                + "; interruttore della batteria: " + backgroundUsage);
        return new SettingsText(settingsPackage, needed,
                Collections.unmodifiableList(forbidden), backgroundUsage);
    }

    private static String string(Resources resources, String packageName, String name) {
        int id = resources.getIdentifier(name, "string", packageName);
        if (id == 0) {
            Log.w(MainActivity.TAG, "testo assente nelle impostazioni: " + name);
            return null;
        }
        try {
            return resources.getString(id);
        } catch (Resources.NotFoundException e) {
            Log.w(MainActivity.TAG, "testo illeggibile nelle impostazioni: " + name, e);
            return null;
        }
    }
}
